/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.Baritone;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.process.IBaritoneProcess;
import baritone.api.utils.Helper;
import baritone.api.utils.SettingsUtil;
import baritone.process.BuildProgress;
import baritone.utils.schematic.SchematicSystem;
import baritone.utils.schematic.litematica.LitematicaHelper;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.tabs.GridLayoutTab;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Starts, pauses and stops builds, shows how far they are and what they still take, and changes settings. It's made of
 * the same parts as the game's own menus, so resource packs change it too.
 */
public class BaritoneScreen extends Screen implements Helper {

    private static final Identifier HEADER = Identifier.withDefaultNamespace("textures/gui/tab_header_background.png");
    private static final Identifier SLOT = Identifier.withDefaultNamespace("container/slot");
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier FIELD = Identifier.withDefaultNamespace("widget/text_field");
    private static final Identifier FIELD_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/text_field_highlighted");
    private static final Identifier BAR = Identifier.withDefaultNamespace("hud/experience_bar_background");
    private static final Identifier BAR_PROGRESS = Identifier.withDefaultNamespace("hud/experience_bar_progress");

    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A0A0;
    private static final int LIGHT_GRAY = 0xFFE0E0E0; // above the list it's brighter
    private static final int RED = 0xFFFF5555;
    private static final int GREEN = 0xFF55FF55;
    private static final int YELLOW = 0xFFFFFF55;
    private static final int XP_GREEN = 0xFF80FF20;

    private static final int FOOTER = 33;
    private static final int ABOVE_LIST = 46;
    private static final int ROW = 24;
    private static final int BAR_WIDTH = 182;
    private static final int VALUE_WIDTH = 110;
    private static final int STAR = 14;

    /**
     * One line of the list
     */
    private record Row(ItemStack icon, String text, String below, int belowColor, boolean selected, Runnable onClick, Settings.Setting<?> setting) {}

    private static int openTab = 0; // so that it opens where it was closed

    private final Baritone baritone = (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
    private final List<Path> schematics = new ArrayList<>();
    private final List<AbstractWidget> content = new ArrayList<>(); // everything but the tabs
    private MenuTabBar tabs;
    private RowList list;
    private Button start;
    private Button place;
    private Button pause;
    private Button stop;
    private EditBox searchBox;
    private EditBox value;
    private Runnable afterClick;

    private Path selectedFile;
    private int selectedPlacement = -1;
    private Settings.Setting<?> selectedSetting;
    private String search = "";
    private String message = "";

    public BaritoneScreen() {
        super(Component.literal("Baritone"));
    }

    @Override
    public boolean isPauseScreen() {
        return false; // it's supposed to keep going
    }

    @Override
    protected void init() {
        content.clear();
        list = null;
        GridLayoutTab build = new GridLayoutTab();
        GridLayoutTab settings = new GridLayoutTab();
        TabManager manager = new TabManager(widget -> {}, widget -> {}, tab -> {
            openTab = tab == build ? 0 : 1;
            message = "";
            list = null;
            showTab();
        }, tab -> {});
        tabs = MenuTabBar.builder(manager, width)
                .addTab(Component.literal("Build"), build)
                .addTab(Component.literal("Settings"), settings)
                .build();
        addRenderableWidget(tabs);
        tabs.arrangeElements(width);
        findSchematics();
        tabs.selectTab(openTab, false);
    }

    private void showTab() {
        double scroll = list == null ? 0 : list.scrollAmount();
        content.forEach(this::removeWidget);
        content.clear();
        start = null;
        place = null;
        pause = null;
        stop = null;
        value = null;
        searchBox = null;
        int top = header() + ABOVE_LIST;
        list = add(new RowList(top, height - FOOTER - top));
        if (openTab == 0) {
            addFooter(
                    start = Button.builder(Component.literal("Start"), b -> startBuild()).build(),
                    place = Button.builder(Component.literal("Place"), b -> showPreview()).build(),
                    pause = Button.builder(Component.literal("Pause"), b -> run(isPaused() ? "resume" : "pause")).build(),
                    stop = Button.builder(Component.literal("Stop"), b -> run("stop")).build(),
                    Button.builder(CommonComponents.GUI_DONE, b -> onClose()).build()
            );
        } else {
            showSettings();
        }
        updateRows();
        list.setScrollAmount(scroll);
    }

    private void showSettings() {
        searchBox = add(new EditBox(font, width / 2 - 100, header() + 7, 200, 20, Component.literal("Search")));
        searchBox.setHint(Component.literal("Search settings..."));
        searchBox.setValue(search);
        searchBox.setResponder(text -> {
            search = text;
            updateRows();
            list.setScrollAmount(0);
        });
        setInitialFocus(searchBox);
        if (selectedSetting == null) {
            Button done = add(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).build());
            done.setRectangle(200, 20, width / 2 - 100, height - FOOTER + 7);
            return;
        }
        value = new EditBox(font, 0, 0, 20, 20, Component.literal(selectedSetting.getName()));
        value.setMaxLength(10_000);
        value.setValue(SettingsUtil.settingValueToString(selectedSetting));
        value.setHighlightPos(0); // so that typing replaces it
        addFooter(
                value,
                Button.builder(Component.literal("Set"), b -> applyValue()).build(),
                Button.builder(Component.literal("Reset"), b -> {
                    reset(selectedSetting);
                    showTab();
                }).build(),
                Button.builder(CommonComponents.GUI_DONE, b -> onClose()).build()
        );
    }

    private <T extends AbstractWidget> T add(T widget) {
        content.add(widget);
        return addRenderableWidget(widget);
    }

    private void addFooter(AbstractWidget... widgets) {
        int each = (rowWidth() - 4 * (widgets.length - 1)) / widgets.length;
        for (int i = 0; i < widgets.length; i++) {
            widgets[i].setRectangle(each, 20, rowLeft() + i * (each + 4), height - FOOTER + 7);
            add(widgets[i]);
        }
    }

    private int header() {
        return tabs.getRectangle().bottom();
    }

    private int rowWidth() {
        return Math.min(310, width - 30);
    }

    private int rowLeft() {
        return (width - rowWidth()) / 2;
    }

    private Path schematicsDir() {
        return mc.gameDirectory.toPath().resolve("schematics");
    }

    private void findSchematics() {
        schematics.clear();
        Path dir = schematicsDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir, 4)) {
            files.filter(Files::isRegularFile)
                    .filter(file -> SchematicSystem.INSTANCE.getByFile(file.toFile()).isPresent())
                    .sorted()
                    .forEach(schematics::add);
        } catch (IOException | UncheckedIOException e) {
            message = "Couldn't read the schematics folder";
        }
    }

    private void run(String command) {
        baritone.getCommandManager().execute(command);
        updateRows();
    }

    private boolean isPaused() {
        return baritone.getBuilderProcess().isPaused() || inControl().filter(p -> p.displayName0().equals("Pause/Resume Commands")).isPresent();
    }

    private Optional<IBaritoneProcess> inControl() {
        return baritone.getPathingControlManager().mostRecentInControl();
    }

    private void startBuild() {
        message = "";
        if (selectedPlacement >= 0) {
            baritone.getBuilderProcess().buildOpenLitematic(selectedPlacement);
        } else if (selectedFile != null) {
            File file = selectedFile.toFile();
            if (!baritone.getBuilderProcess().build(file.getName(), file, baritone.getPlayerContext().playerFeet())) {
                message = "Couldn't load " + file.getName();
            }
        }
        updateRows();
        list.setScrollAmount(0);
    }

    private void showPreview() {
        if (baritone.getBuildPreview().show(selectedFile.toFile(), baritone.getPlayerContext().playerFeet())) {
            onClose();
        } else {
            message = "Couldn't load " + selectedFile.getFileName();
        }
    }

    private void applyValue() {
        try {
            SettingsUtil.parseAndApply(Baritone.settings(), selectedSetting.getName().toLowerCase(Locale.US), value.getValue());
            SettingsUtil.save(Baritone.settings());
            message = "";
        } catch (Exception e) {
            message = "That doesn't work for " + selectedSetting.getName();
        }
        updateRows();
    }

    private void reset(Settings.Setting<?> setting) {
        setting.reset();
        SettingsUtil.save(Baritone.settings());
        message = "";
    }

    @SuppressWarnings("unchecked")
    private void change(Settings.Setting<?> setting) {
        message = "";
        if (setting.getValueClass() == Boolean.class) {
            Settings.Setting<Boolean> toggle = (Settings.Setting<Boolean>) setting;
            toggle.value = !toggle.value;
            SettingsUtil.save(Baritone.settings());
        } else {
            selectedSetting = setting;
            // this replaces the list, so wait until it's done with the click
            afterClick = () -> {
                showTab();
                setFocused(value);
            };
        }
    }

    private void toggleFavorite(Settings.Setting<?> setting) {
        List<String> favorites = new ArrayList<>(Baritone.settings().favoriteSettings.value); // the default one has to stay empty
        if (!favorites.remove(setting.getName())) {
            favorites.add(setting.getName());
        }
        if (favorites.isEmpty()) {
            Baritone.settings().favoriteSettings.reset(); // an empty list can't be loaded again
        } else {
            Baritone.settings().favoriteSettings.value = favorites;
        }
        SettingsUtil.save(Baritone.settings());
    }

    @Override
    public void tick() {
        super.tick();
        updateRows();
    }

    private void updateRows() {
        List<Row> rows = new ArrayList<>();
        if (openTab == 1) {
            addSettings(rows);
        } else {
            boolean building = baritone.getBuilderProcess().isActive();
            if (building) {
                addMaterials(rows);
            } else {
                addSchematics(rows);
            }
            boolean busy = inControl().isPresent() || baritone.getPathingBehavior().isPathing();
            start.active = !building && (selectedFile != null || selectedPlacement >= 0);
            place.active = !building && selectedFile != null; // Litematica already shows its own
            pause.active = busy;
            pause.setMessage(Component.literal(isPaused() ? "Resume" : "Pause"));
            stop.active = busy;
        }
        list.rows = rows;
        list.refreshScrollAmount();
    }

    private void addSettings(List<Row> rows) {
        String wanted = search.toLowerCase(Locale.US).replace(" ", "");
        List<String> favorites = Baritone.settings().favoriteSettings.value;
        List<Settings.Setting<?>> settings = new ArrayList<>(Baritone.settings().allSettings);
        settings.sort(Comparator.comparing(setting -> !favorites.contains(setting.getName()))); // everything else stays in order
        for (Settings.Setting<?> setting : settings) {
            if (setting.isJavaOnly() || setting == Baritone.settings().favoriteSettings || !setting.getName().toLowerCase(Locale.US).contains(wanted)) {
                continue;
            }
            rows.add(new Row(ItemStack.EMPTY, setting.getName(), "", WHITE, setting == selectedSetting, () -> change(setting), setting));
        }
    }

    private void addMaterials(List<Row> rows) {
        BuildProgress progress = baritone.getBuilderProcess().getProgress();
        if (progress == null || progress.latest() == null) {
            return;
        }
        Map<Item, Integer> needed = progress.latest().needed();
        Map<Item, Integer> missing = progress.latest().missing(baritone.getBuilderProcess().countInventory());
        missing.forEach((item, amount) -> rows.add(material(item, amount + " missing, " + needed.get(item) + " needed", RED)));
        needed.forEach((item, amount) -> {
            if (!missing.containsKey(item)) {
                rows.add(material(item, amount + " needed, you have enough", GREEN));
            }
        });
    }

    private Row material(Item item, String below, int color) {
        ItemStack stack = new ItemStack(item);
        return new Row(stack, item.getName(stack).getString(), below, color, false, null, null);
    }

    private void addSchematics(List<Row> rows) {
        if (LitematicaHelper.isLitematicaPresent()) {
            for (int i = 0; LitematicaHelper.hasLoadedSchematic(i); i++) {
                int index = i;
                rows.add(new Row(new ItemStack(Items.FILLED_MAP), "Litematica placement " + (i + 1), "Builds it where it's placed", GRAY, selectedPlacement == i, () -> {
                    selectedPlacement = index;
                    selectedFile = null;
                }, null));
            }
        }
        for (Path file : schematics) {
            rows.add(new Row(new ItemStack(Items.PAPER), schematicsDir().relativize(file).toString(), "Builds it where you stand", GRAY, file.equals(selectedFile), () -> {
                selectedFile = file;
                selectedPlacement = -1;
            }, null));
        }
    }

    @Override
    protected void extractMenuBackground(GuiGraphicsExtractor graphics) {
        // the same as in the create world screen
        graphics.blit(GuiPipeline.TEXTURED, HEADER, 0, 0, 0, 0, width, header(), 16, 16);
        extractMenuBackground(graphics, 0, header(), width, height - header());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        if (openTab == 0) {
            drawStatus(graphics);
        } else {
            drawHint(graphics);
        }
        if (list.rows.isEmpty()) {
            graphics.centeredText(font, emptyText(), width / 2, list.getY() + list.getHeight() / 2 - 4, GRAY);
        }
    }

    private String emptyText() {
        if (openTab == 1) {
            return "No setting has that name";
        }
        if (!baritone.getBuilderProcess().isActive()) {
            return "Put schematics in the schematics folder";
        }
        BuildProgress progress = baritone.getBuilderProcess().getProgress();
        return progress == null || progress.latest() == null ? "Counting..." : "Nothing left to place";
    }

    private void drawHint(GuiGraphicsExtractor graphics) {
        Row hovered = list.rowAt(graphics.mouseX(), graphics.mouseY());
        String hint = "Click a star to keep that setting on top";
        if (hovered != null && hovered.setting() != null) {
            hint = "Default: " + SettingsUtil.settingDefaultToString(hovered.setting()) + ", right click to reset";
        }
        drawCentered(graphics, message.isEmpty() ? hint : message, header() + 32, message.isEmpty() ? LIGHT_GRAY : RED);
    }

    private void drawStatus(GuiGraphicsExtractor graphics) {
        int y = header() + 4;
        BuildProgress progress = baritone.getBuilderProcess().getProgress();
        String status = isPaused() ? "Paused" : inControl().map(IBaritoneProcess::displayName).orElse("Not doing anything");
        int waiting = baritone.getJobQueue().getJobs().size();
        if (waiting > 0) {
            status += ", " + waiting + (waiting == 1 ? " more job" : " more jobs") + " after that";
        }
        if (progress == null || progress.latest() == null) {
            drawCentered(graphics, status, y + 8, WHITE);
            boolean idle = !baritone.getBuilderProcess().isActive();
            drawCentered(graphics, !message.isEmpty() ? message : idle ? "Pick what to build" : "", y + 21, message.isEmpty() ? LIGHT_GRAY : RED);
            return;
        }
        drawCentered(graphics, status, y, WHITE);
        BuildProgress.Count count = progress.latest();
        int all = count.total() + count.toRemove();
        double done = all == 0 ? 1 : (double) count.correct() / all;
        int x = (width - BAR_WIDTH) / 2;
        graphics.blitSprite(GuiPipeline.TEXTURED, BAR, x, y + 22, BAR_WIDTH, 5);
        int filled = (int) (BAR_WIDTH * done);
        if (filled > 0) {
            graphics.blitSprite(GuiPipeline.TEXTURED, BAR_PROGRESS, BAR_WIDTH, 5, 0, 0, x, y + 22, filled, 5);
        }
        // like the level above the hotbar
        String percent = (int) (done * 100) + "%";
        int px = (width - font.width(percent)) / 2;
        int py = y + 14;
        graphics.text(font, percent, px + 1, py, 0xFF000000, false);
        graphics.text(font, percent, px - 1, py, 0xFF000000, false);
        graphics.text(font, percent, px, py + 1, 0xFF000000, false);
        graphics.text(font, percent, px, py - 1, 0xFF000000, false);
        graphics.text(font, percent, px, py, XP_GREEN, false);
        String details = count.correct() + " of " + count.total() + " blocks";
        if (count.toRemove() > 0) {
            details += ", " + count.toRemove() + " to remove";
        }
        if (progress.secondsLeft().isPresent() && !isPaused()) {
            details += ", " + BuildProgress.formatSeconds(progress.secondsLeft().getAsInt()) + " left";
        }
        drawCentered(graphics, details, y + 30, LIGHT_GRAY);
    }

    private void drawCentered(GuiGraphicsExtractor graphics, String text, int y, int color) {
        graphics.centeredText(font, font.plainSubstrByWidth(text, width - 20), width / 2, y, color);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean clicked = super.mouseClicked(event, doubleClick);
        if (afterClick != null) {
            Runnable action = afterClick;
            afterClick = null;
            action.run();
        }
        if (searchBox != null && !(getFocused() instanceof EditBox)) {
            setFocused(searchBox); // so that typing always searches
        }
        return clicked;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (tabs.keyPressed(event)) {
            return true;
        }
        if (value != null && value.isFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            applyValue();
            return true;
        }
        if (!(getFocused() instanceof EditBox) && BaritoneKeys.OPEN_SCREEN.matches(event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private class RowList extends AbstractScrollArea {

        private List<Row> rows = new ArrayList<>();

        private RowList(int y, int height) {
            super(0, y, BaritoneScreen.this.width, height, Component.literal("List"), defaultSettings(ROW / 2));
        }

        @Override
        protected int contentHeight() {
            return rows.size() * ROW + 8;
        }

        @Override
        protected int scrollBarX() {
            return rowLeft() + rowWidth() + 8;
        }

        private Row rowAt(double x, double y) {
            if (x < rowLeft() || x >= rowLeft() + rowWidth() || y < getY() || y >= getBottom()) {
                return null;
            }
            int row = Math.floorDiv((int) (y - getY() - 4 + scrollAmount()), ROW);
            return row >= 0 && row < rows.size() ? rows.get(row) : null;
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (updateScrolling(event)) {
                return true;
            }
            Row row = rowAt(event.x(), event.y());
            if (row == null) {
                return false;
            }
            Runnable action = null;
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                boolean star = row.setting() != null && event.x() < rowLeft() + 4 + STAR;
                action = star ? () -> toggleFavorite(row.setting()) : row.onClick();
            } else if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && row.setting() != null) {
                action = () -> reset(row.setting());
            }
            if (action == null) {
                return false;
            }
            AbstractWidget.playButtonClickSound(mc.getSoundManager());
            action.run();
            updateRows();
            return true;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics) {
            Screen.extractMenuBackgroundTexture(graphics, INWORLD_MENU_LIST_BACKGROUND, getX(), getY(), getRight(), getBottom() + (int) scrollAmount(), getWidth(), getHeight());
            graphics.enableScissor(getX(), getY(), getRight(), getBottom());
            Row hovered = rowAt(graphics.mouseX(), graphics.mouseY());
            for (int i = 0; i < rows.size(); i++) {
                int y = getY() + 4 + i * ROW - (int) scrollAmount();
                if (y + ROW > getY() && y < getBottom()) {
                    drawRow(graphics, rows.get(i), y, rows.get(i) == hovered);
                }
            }
            graphics.disableScissor();
            Screen.extractListSeparators(graphics, getX(), getY(), getBottom(), getWidth(), 2, true);
            extractScrollbar(graphics);
        }

        private void drawRow(GuiGraphicsExtractor graphics, Row row, int y, boolean hovered) {
            int left = rowLeft();
            int right = left + rowWidth();
            if (row.selected() || hovered && row.onClick() != null && row.setting() == null) {
                graphics.fill(left, y, right, y + ROW, row.selected() ? WHITE : 0xFF808080);
                graphics.fill(left + 1, y + 1, right - 1, y + ROW - 1, 0xFF000000);
            }
            if (row.setting() != null) {
                drawSetting(graphics, row, y, hovered);
                return;
            }
            graphics.blitSprite(GuiPipeline.TEXTURED, SLOT, left + 3, y + 3, 18, 18);
            graphics.item(row.icon(), left + 4, y + 4);
            int space = right - left - 30;
            graphics.text(font, font.plainSubstrByWidth(row.text(), space), left + 26, y + 3, WHITE);
            graphics.text(font, font.plainSubstrByWidth(row.below(), space), left + 26, y + 13, row.belowColor());
        }

        private void drawSetting(GuiGraphicsExtractor graphics, Row row, int y, boolean hovered) {
            int left = rowLeft();
            int right = left + rowWidth() - 2;
            Settings.Setting<?> setting = row.setting();
            boolean favorite = Baritone.settings().favoriteSettings.value.contains(setting.getName());
            graphics.text(font, favorite ? "\u2605" : "\u2606", left + 4, y + 8, favorite ? YELLOW : GRAY);
            int x = left + 4 + STAR;
            graphics.text(font, font.plainSubstrByWidth(setting.getName(), right - VALUE_WIDTH - 4 - x), x, y + 8, WHITE);
            int color = setting.value.equals(setting.defaultValue) ? WHITE : YELLOW;
            int buttonLeft = right - VALUE_WIDTH;
            if (setting.value instanceof Boolean on) {
                graphics.blitSprite(GuiPipeline.TEXTURED, hovered ? BUTTON_HIGHLIGHTED : BUTTON, buttonLeft, y + 2, VALUE_WIDTH, 20);
                graphics.centeredText(font, on ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, buttonLeft + VALUE_WIDTH / 2, y + 8, color);
            } else {
                graphics.blitSprite(GuiPipeline.TEXTURED, hovered ? FIELD_HIGHLIGHTED : FIELD, buttonLeft, y + 2, VALUE_WIDTH, 20);
                graphics.text(font, font.plainSubstrByWidth(SettingsUtil.settingValueToString(setting), VALUE_WIDTH - 8), buttonLeft + 4, y + 8, color);
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
