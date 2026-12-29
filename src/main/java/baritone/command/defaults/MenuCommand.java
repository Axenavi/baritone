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

package baritone.command.defaults;

import baritone.api.IBaritone;
import baritone.api.command.Command;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import baritone.utils.BaritoneKeys;
import baritone.utils.BaritoneScreen;
import net.minecraft.client.Minecraft;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class MenuCommand extends Command {

    public MenuCommand(IBaritone baritone) {
        super(baritone, "menu", "gui", "ui");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        args.requireMax(0);
        // the chat closes after this, and would take our screen with it
        Minecraft mc = Minecraft.getInstance();
        mc.schedule(() -> mc.gui.setScreen(new BaritoneScreen()));
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) {
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Open the Baritone screen";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Opens a screen to start, pause and stop builds, to see what they still need, and to change settings.",
                "",
                "You can also open it with a key, " + BaritoneKeys.OPEN_SCREEN.getTranslatedKeyMessage().getString() + " at the moment. It's in the controls menu under Miscellaneous.",
                "",
                "Usage:",
                "> menu"
        );
    }
}
