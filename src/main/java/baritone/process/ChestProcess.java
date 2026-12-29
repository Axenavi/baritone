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

package baritone.process;

import baritone.Baritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.Rotation;
import baritone.api.utils.RotationUtils;
import baritone.cache.MarkedChests;
import baritone.pathing.movement.CalculationContext;
import baritone.utils.BaritoneProcessHelper;
import baritone.utils.PathingCommandContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Goes to the marked chests to get something or to put something away, while whatever needed that waits
 */
public final class ChestProcess extends BaritoneProcessHelper {

    private static final int TICKS_TO_OPEN = 60;
    private static final int TICKS_UNTIL_CONTENTS = 4;
    private static final int MAX_TICKS_UNTIL_CONTENTS = 100;

    private final MarkedChests chests;
    private final Map<BlockPos, Map<Item, Integer>> seen = new HashMap<>(); // what was in there when we closed it

    private boolean active;
    private Map<Item, Integer> wanted; // how many we want to end up with, the most urgent first. null if we're putting things away
    private Map<Item, Integer> kept; // how many we don't put away
    private IBaritoneProcess owner;
    private Supplier<CalculationContext> context;
    private Consumer<Map<Item, Integer>> whenDone;
    private Map<Item, Integer> before;
    private List<BlockPos> left;
    private BlockPos current;
    private int ticksThere;
    private int ticksOpen;
    private int cooldown;
    private boolean outOfRoom;

    public ChestProcess(Baritone baritone) {
        super(baritone);
        this.chests = new MarkedChests(baritone);
    }

    public MarkedChests getChests() {
        return chests;
    }

    /**
     * @param wanted   how many of each item we want to have in the end, the most urgent first
     * @param kept     how many of each item to never put away if we need the room
     * @param owner    what's waiting for this
     * @param context  how to get there, null for the usual way
     * @param whenDone gets how much we got of each item
     */
    public void restock(Map<Item, Integer> wanted, Map<Item, Integer> kept, IBaritoneProcess owner, Supplier<CalculationContext> context, Consumer<Map<Item, Integer>> whenDone) {
        start(wanted, kept, owner, context, whenDone);
    }

    /**
     * @param kept     how many of each item to keep
     * @param owner    what's waiting for this, null if nothing is
     * @param whenDone gets how much we put away of each item
     */
    public void dropOff(Map<Item, Integer> kept, IBaritoneProcess owner, Consumer<Map<Item, Integer>> whenDone) {
        start(null, kept, owner, null, whenDone);
    }

    /**
     * @param failed gets called if none of the chests took anything
     * @return whether we're on our way
     */
    public boolean dropOffIfFull(Map<Item, Integer> kept, IBaritoneProcess owner, Runnable failed) {
        List<ItemStack> items = ctx.player().getInventory().getNonEquipmentItems();
        if (!Baritone.settings().mineDropOff.value || chests.all().isEmpty() || items.stream().anyMatch(ItemStack::isEmpty) || slotToPutAway(items, kept) == -1) {
            return false;
        }
        dropOff(kept, owner, moved -> {
            if (owner.isActive() && moved.isEmpty()) {
                failed.run();
            }
        });
        return true;
    }

    static boolean hasRoomFor(List<ItemStack> items, ItemStack stack) {
        return items.stream().anyMatch(item -> item.isEmpty() || ItemStack.isSameItemSameComponents(item, stack) && item.getCount() < item.getMaxStackSize());
    }

    private void start(Map<Item, Integer> wanted, Map<Item, Integer> kept, IBaritoneProcess owner, Supplier<CalculationContext> context, Consumer<Map<Item, Integer>> whenDone) {
        this.wanted = wanted;
        this.kept = kept;
        this.owner = owner;
        this.context = context;
        this.whenDone = whenDone;
        before = count(ctx.player().getInventory().getNonEquipmentItems());
        left = new ArrayList<>(chests.all());
        BlockPos feet = ctx.playerFeet();
        left.sort(Comparator.<BlockPos>comparingInt(this::promising).thenComparingDouble(pos -> pos.distSqr(feet)));
        current = null;
        outOfRoom = false;
        active = true;
        logDirect(wanted != null ? "Getting more from the marked chests" : "Putting things into the marked chests");
    }

    /**
     * @return lower is better
     */
    private int promising(BlockPos pos) {
        Map<Item, Integer> content = seen.get(pos);
        if (content == null || wanted == null) {
            return 1;
        }
        return content.keySet().stream().anyMatch(wanted::containsKey) ? 0 : 2;
    }

    /**
     * @return whether it was in one of the chests the last time that we looked
     */
    boolean hasSeen(Item item) {
        return chests.all().stream().anyMatch(pos -> seen.containsKey(pos) && seen.get(pos).containsKey(item));
    }

    boolean hasSeenAll() {
        return seen.keySet().containsAll(chests.all());
    }

    public boolean isWorkingFor(IBaritoneProcess process) {
        return active && owner == process;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        baritone.getInputOverrideHandler().clearAllKeys();
        if (current == null) {
            if (left.isEmpty() || outOfRoom || nothingLeftToDo()) {
                return finish();
            }
            current = left.remove(0);
            ticksThere = 0;
            ticksOpen = 0;
            calcFailed = false; // that was about something else
        }
        AbstractContainerMenu menu = ctx.player().containerMenu;
        if (menu != ctx.player().inventoryMenu) {
            if (ticksThere == 0) {
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE); // someone opened something, that's not ours
            }
            // the server sends what's inside separately, and until then it looks empty
            boolean arrived = menu.getStateId() != 0 || ticksOpen >= MAX_TICKS_UNTIL_CONTENTS;
            if (++ticksOpen > TICKS_UNTIL_CONTENTS && arrived && --cooldown <= 0) {
                cooldown = Math.max(1, Baritone.settings().ticksBetweenInventoryMoves.value);
                if (!moveNext(menu)) {
                    seen.put(current, count(menu.slots.stream().filter(slot -> !isOurs(slot)).map(Slot::getItem).toList()));
                    ctx.player().closeContainer();
                    current = null;
                }
            }
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (ticksOpen > 0) {
            // it was closed before we were done, so don't open it over and over again
            current = null;
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (calcFailed) {
            logDirect("Can't get to the chest at " + format(current));
            current = null;
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (ctx.world().isLoaded(current) && !isChest(ctx.world().getBlockState(current)) && current.distSqr(ctx.playerFeet()) < 32 * 32) {
            logDirect("The marked chest at " + format(current) + " isn't there anymore");
            chests.remove(current);
            seen.remove(current);
            current = null;
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        Goal goal = new GoalGetToBlock(current);
        if (goal.isInGoal(ctx.playerFeet()) && isSafeToCancel) {
            open();
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (context != null) {
            return new PathingCommandContext(goal, PathingCommandType.REVALIDATE_GOAL_AND_PATH, context.get());
        }
        return new PathingCommand(goal, PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    private void open() {
        Optional<Rotation> rotation = RotationUtils.reachable(ctx, current, ctx.playerController().getBlockReachDistance());
        if (++ticksThere > TICKS_TO_OPEN) {
            logDirect("Can't open the chest at " + format(current));
            current = null;
            return;
        }
        if (!rotation.isPresent()) {
            return;
        }
        baritone.getLookBehavior().updateTarget(rotation.get(), true);
        // while sneaking we'd place something against it
        if (ticksThere % 10 == 5 && !ctx.player().isShiftKeyDown() && ctx.isLookingAt(current)) {
            ctx.playerController().processRightClickBlock(ctx.player(), ctx.world(), InteractionHand.MAIN_HAND, (BlockHitResult) ctx.objectMouseOver());
            ctx.player().swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        }
    }

    private boolean nothingLeftToDo() {
        List<ItemStack> items = ctx.player().getInventory().getNonEquipmentItems();
        if (wanted == null) {
            return slotToPutAway(items, kept) == -1;
        }
        Map<Item, Integer> have = count(items);
        return wanted.entrySet().stream().allMatch(e -> have.getOrDefault(e.getKey(), 0) >= e.getValue());
    }

    /**
     * @return false if there's nothing else to do here
     */
    private boolean moveNext(AbstractContainerMenu menu) {
        if (wanted == null) {
            return putAway(menu);
        }
        Map<Item, Integer> have = count(ctx.player().getInventory().getNonEquipmentItems());
        for (Map.Entry<Item, Integer> want : wanted.entrySet()) {
            if (have.getOrDefault(want.getKey(), 0) >= want.getValue()) {
                continue;
            }
            for (Slot slot : menu.slots) {
                if (isOurs(slot) || !slot.getItem().is(want.getKey())) {
                    continue;
                }
                if (quickMove(menu, slot)) {
                    return true;
                }
                // no room for it. what we picked up on the way might as well stay here
                if (putAway(menu)) {
                    return true;
                }
                outOfRoom = true;
                return false;
            }
        }
        return false;
    }

    private boolean putAway(AbstractContainerMenu menu) {
        List<ItemStack> items = new ArrayList<>(ctx.player().getInventory().getNonEquipmentItems());
        while (true) {
            int index = slotToPutAway(items, kept);
            if (index == -1) {
                return false;
            }
            for (Slot slot : menu.slots) {
                if (isOurs(slot) && slot.getContainerSlot() == index && quickMove(menu, slot)) {
                    return true;
                }
            }
            items.set(index, ItemStack.EMPTY); // it's full, but maybe something else still fits onto a stack
        }
    }

    /**
     * @return whether anything moved
     */
    private boolean quickMove(AbstractContainerMenu menu, Slot slot) {
        int amount = slot.getItem().getCount();
        ctx.playerController().windowClick(menu.containerId, slot.index, 0, ContainerInput.QUICK_MOVE, ctx.player());
        return slot.getItem().getCount() != amount;
    }

    private static boolean isOurs(Slot slot) {
        return slot.container instanceof Inventory;
    }

    /**
     * @param kept how many of each item we want to keep
     * @return a stack that can go as a whole, -1 if there's none
     */
    static int slotToPutAway(List<ItemStack> items, Map<Item, Integer> kept) {
        Map<Item, Integer> have = count(items);
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty() || stack.isDamageableItem()) {
                continue; // nobody wants to lose their pickaxe
            }
            if (have.get(stack.getItem()) - stack.getCount() >= kept.getOrDefault(stack.getItem(), 0)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * What we have right now is what we keep, and also enough to climb and bridge
     */
    public static Map<Item, Integer> keepAtLeast(Map<Item, Integer> have) {
        return keepAtLeast(have, Baritone.settings().acceptableThrowawayItems.value);
    }

    static Map<Item, Integer> keepAtLeast(Map<Item, Integer> have, List<Item> throwaway) {
        Map<Item, Integer> kept = new HashMap<>(have);
        for (Item item : throwaway) {
            kept.merge(item, 64, Math::max);
        }
        return kept;
    }

    public static Map<Item, Integer> count(List<ItemStack> items) {
        Map<Item, Integer> result = new HashMap<>();
        for (ItemStack stack : items) {
            if (!stack.isEmpty()) {
                result.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        return result;
    }

    private PathingCommand finish() {
        Map<Item, Integer> now = count(ctx.player().getInventory().getNonEquipmentItems());
        Map<Item, Integer> moved = new HashMap<>();
        (wanted != null ? now : before).forEach((item, amount) -> {
            int difference = wanted != null ? amount - before.getOrDefault(item, 0) : amount - now.getOrDefault(item, 0);
            if (difference > 0) {
                moved.put(item, difference);
            }
        });
        Consumer<Map<Item, Integer>> whenDone = this.whenDone;
        onLostControl();
        whenDone.accept(moved);
        return null;
    }

    public static boolean isChest(BlockState state) {
        return state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock || state.getBlock() instanceof ShulkerBoxBlock || state.getBlock() instanceof EnderChestBlock;
    }

    /**
     * @return where the other half of a double chest is
     */
    public static Optional<BlockPos> otherHalf(BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return Optional.empty();
        }
        return Optional.of(pos.relative(ChestBlock.getConnectedDirection(state)));
    }

    public static String format(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    @Override
    public void onLostControl() {
        if (active && ticksOpen > 0 && ctx.player() != null && ctx.player().containerMenu != ctx.player().inventoryMenu) {
            ctx.player().closeContainer();
        }
        active = false;
        wanted = null;
        kept = null;
        owner = null;
        context = null;
        whenDone = null;
        before = null;
        left = null;
        current = null;
        ticksOpen = 0;
        ticksThere = 0;
    }

    @Override
    public String displayName0() {
        return (wanted != null ? "Getting more from " : "Putting things into ") + (current == null ? "the marked chests" : "the chest at " + format(current));
    }

    @Override
    public double priority() {
        return -0.5; // above what's waiting for this, but below the pause command
    }

    @Override
    public boolean isTemporary() {
        return true; // so that what's waiting for this isn't cancelled
    }
}
