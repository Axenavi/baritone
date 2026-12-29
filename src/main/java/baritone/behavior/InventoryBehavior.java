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

package baritone.behavior;

import baritone.Baritone;
import baritone.api.event.events.TickEvent;
import baritone.api.utils.Helper;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.OptionalInt;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;

public final class InventoryBehavior extends Behavior implements Helper {

    int ticksSinceLastInventoryMove;
    int[] lastTickRequestedMove; // not everything asks every tick, so remember the request while coming to a halt
    private final long[] lastUsed = new long[9]; // for each hotbar slot
    private long now;
    private int[] cameFrom; // for each slot, where what's in there was before we started swapping. null if we didn't
    private final Item[] hotbarBefore = new Item[9];
    private int idleTicks;
    public InventoryBehavior(Baritone baritone) {
        super(baritone);
    }

    @Override
    public void onTick(TickEvent event) {
        if (event.getType() == TickEvent.Type.OUT) {
            lastTickRequestedMove = null;
            cameFrom = null;
            return;
        }
        lastUsed[ctx.player().getInventory().getSelectedSlot()] = ++now;
        boolean busy = baritone.getPathingBehavior().isPathing()
                || baritone.getPathingControlManager().mostRecentInControl().filter(process -> !process.isTemporary()).isPresent();
        idleTicks = busy ? 0 : idleTicks + 1;
        if (!Baritone.settings().allowInventory.value) {
            return;
        }
        if (ctx.player().containerMenu != ctx.player().inventoryMenu) {
            // we have a crafting table or a chest or something open
            return;
        }
        ticksSinceLastInventoryMove++;
        if (idleTicks > 20 && cameFrom != null) {
            restoreHotbar();
            return;
        }
        // everything else gets swapped in once it's needed, but we can't come to a halt in the middle of a jump
        if (Baritone.settings().inventoryMoveOnlyIfStationary.value && baritone.getPathingBehavior().isPathing()) {
            int throwaway = firstValidThrowaway();
            if (throwaway >= 9) { // aka there are none on the hotbar, but there are some in main inventory
                bringToHotbar(throwaway);
            }
        }
        if (lastTickRequestedMove != null) {
            logDebug("Remembering to move " + lastTickRequestedMove[0] + " " + lastTickRequestedMove[1] + " from a previous tick");
            requestSwapWithHotBar(lastTickRequestedMove[0], lastTickRequestedMove[1]);
        }
    }

    private void restoreHotbar() {
        if (!ctx.player().inventoryMenu.getCarried().isEmpty()) {
            return; // someone is sorting their inventory right now
        }
        NonNullList<ItemStack> items = ctx.player().getInventory().getNonEquipmentItems();
        // if it's used up or was moved by hand then leave that slot alone
        int[] swap = Baritone.settings().restoreHotbar.value ? nextSwapBack(cameFrom, (slot, hotbar) -> items.get(slot).getItem() == hotbarBefore[hotbar]) : null;
        if (swap == null) {
            cameFrom = null;
            lastTickRequestedMove = null;
        } else {
            requestSwapWithHotBar(swap[0], swap[1]);
        }
    }

    /**
     * @param cameFrom   for each slot, where its content was originally
     * @param stillThere whether the first slot still has what was originally in the second one
     * @return which slot to swap with which hotbar slot next, or null if everything is where it should be
     */
    static int[] nextSwapBack(int[] cameFrom, BiPredicate<Integer, Integer> stillThere) {
        for (int hotbar = 0; hotbar < 9; hotbar++) {
            if (cameFrom[hotbar] == hotbar) {
                continue;
            }
            for (int slot = 0; slot < cameFrom.length; slot++) {
                if (cameFrom[slot] == hotbar && stillThere.test(slot, hotbar)) {
                    return new int[]{slot, hotbar};
                }
            }
        }
        return null;
    }

    private void rememberSwap(int inInventory, int inHotbar) {
        if (cameFrom == null) {
            cameFrom = IntStream.range(0, 36).toArray();
            for (int i = 0; i < 9; i++) {
                hotbarBefore[i] = ctx.player().getInventory().getNonEquipmentItems().get(i).getItem();
            }
        }
        int from = cameFrom[inInventory];
        cameFrom[inInventory] = cameFrom[inHotbar];
        cameFrom[inHotbar] = from;
    }

    public boolean attemptToPutOnHotbar(int inMainInvy, Predicate<Integer> disallowedHotbar) {
        OptionalInt destination = getTempHotbarSlot(disallowedHotbar);
        if (destination.isPresent()) {
            if (!requestSwapWithHotBar(inMainInvy, destination.getAsInt())) {
                return false;
            }
        }
        return true;
    }

    public OptionalInt getTempHotbarSlot(Predicate<Integer> disallowedHotbar) {
        return slotToSwapOut(slot -> ctx.player().getInventory().getNonEquipmentItems().get(slot).isEmpty(), lastUsed, disallowedHotbar);
    }

    /**
     * @return an empty slot if there is one, otherwise the one that hasn't been used for the longest time
     */
    static OptionalInt slotToSwapOut(IntPredicate empty, long[] lastUsed, Predicate<Integer> disallowed) {
        int best = -1;
        for (int i = 0; i < lastUsed.length; i++) {
            if (disallowed.test(i)) {
                continue;
            }
            if (empty.test(i)) {
                return OptionalInt.of(i);
            }
            if (best == -1 || lastUsed[i] < lastUsed[best]) {
                best = i;
            }
        }
        return best == -1 ? OptionalInt.empty() : OptionalInt.of(best);
    }

    /**
     * @param slot anywhere in the inventory
     * @return where it is on the hotbar now, or empty if it can't be moved there yet
     */
    public OptionalInt bringToHotbar(int slot) {
        if (slot < 9) {
            return OptionalInt.of(slot);
        }
        OptionalInt destination = getTempHotbarSlot(i -> false);
        if (!destination.isPresent() || !requestSwapWithHotBar(slot, destination.getAsInt())) {
            return OptionalInt.empty();
        }
        return destination;
    }

    /**
     * Whether something in this slot can be in our hand right away, even while we're falling
     */
    public static boolean isWithinReach(int slot) {
        return Inventory.isHotbarSlot(slot)
                || (slot >= 9 && slot < 36 && Baritone.settings().allowInventory.value && !Baritone.settings().inventoryMoveOnlyIfStationary.value);
    }

    private boolean requestSwapWithHotBar(int inInventory, int inHotbar) {
        if (ctx.player().containerMenu != ctx.player().inventoryMenu) {
            return false; // the server ignores it while there's a chest or something open
        }
        lastTickRequestedMove = new int[]{inInventory, inHotbar};
        if (ticksSinceLastInventoryMove < Baritone.settings().ticksBetweenInventoryMoves.value) {
            logDebug("Inventory move requested but delaying " + ticksSinceLastInventoryMove + " " + Baritone.settings().ticksBetweenInventoryMoves.value);
            return false;
        }
        if (Baritone.settings().inventoryMoveOnlyIfStationary.value && !baritone.getInventoryPauserProcess().stationaryForInventoryMove()) {
            logDebug("Inventory move requested but delaying until stationary");
            return false;
        }
        rememberSwap(inInventory, inHotbar);
        ctx.playerController().windowClick(ctx.player().inventoryMenu.containerId, inInventory < 9 ? inInventory + 36 : inInventory, inHotbar, ContainerInput.SWAP, ctx.player());
        ticksSinceLastInventoryMove = 0;
        lastTickRequestedMove = null;
        lastUsed[inHotbar] = ++now;
        return true;
    }

    private int firstValidThrowaway() { // TODO offhand idk
        NonNullList<ItemStack> invy = ctx.player().getInventory().getNonEquipmentItems();
        for (int i = 0; i < invy.size(); i++) {
            if (Baritone.settings().acceptableThrowawayItems.value.contains(invy.get(i).getItem())) {
                return i;
            }
        }
        return -1;
    }

    private void selectNothingToPlace() {
        // what we asked for isn't there yet, so at least don't place whatever we happen to be holding
        for (int i = 0; i < 9; i++) {
            if (!(ctx.player().getInventory().getNonEquipmentItems().get(i).getItem() instanceof BlockItem)) {
                ctx.player().getInventory().setSelectedSlot(i);
                return;
            }
        }
    }

    public boolean hasGenericThrowaway() {
        for (Item item : Baritone.settings().acceptableThrowawayItems.value) {
            if (throwaway(false, stack -> item.equals(stack.getItem()))) {
                return true;
            }
        }
        return false;
    }

    public boolean selectThrowawayForLocation(boolean select, int x, int y, int z) {
        BlockState maybe = baritone.getBuilderProcess().placeAt(x, y, z, baritone.bsi.get0(x, y, z));
        if (maybe != null && throwaway(select, stack -> stack.getItem() instanceof BlockItem && maybe.equals(((BlockItem) stack.getItem()).getBlock().getStateForPlacement(new BlockPlaceContext(new UseOnContext(ctx.world(), ctx.player(), InteractionHand.MAIN_HAND, stack, new BlockHitResult(new Vec3(ctx.player().position().x, ctx.player().position().y, ctx.player().position().z), Direction.UP, ctx.playerFeet(), false)) {}))))) {
            return true; // gotem
        }
        if (maybe != null && throwaway(select, stack -> stack.getItem() instanceof BlockItem && ((BlockItem) stack.getItem()).getBlock().equals(maybe.getBlock()))) {
            return true;
        }
        for (Item item : Baritone.settings().acceptableThrowawayItems.value) {
            if (throwaway(select, stack -> item.equals(stack.getItem()))) {
                return true;
            }
        }
        return false;
    }

    public boolean throwaway(boolean select, Predicate<? super ItemStack> desired) {
        return throwaway(select, desired, Baritone.settings().allowInventory.value);
    }

    public boolean throwaway(boolean select, Predicate<? super ItemStack> desired, boolean allowInventory) {
        LocalPlayer p = ctx.player();
        NonNullList<ItemStack> inv = p.getInventory().getNonEquipmentItems();
        for (int i = 0; i < 9; i++) {
            ItemStack item = inv.get(i);
            // this usage of settings() is okay because it's only called once during pathing
            // (while creating the CalculationContext at the very beginning)
            // and then it's called during execution
            // since this function is never called during cost calculation, we don't need to migrate
            // acceptableThrowawayItems to the CalculationContext
            if (desired.test(item)) {
                if (select) {
                    p.getInventory().setSelectedSlot(i);
                }
                return true;
            }
        }
        if (desired.test(p.getItemBySlot(EquipmentSlot.OFFHAND))) {
            // main hand takes precedence over off hand
            // that means that if we have block A selected in main hand and block B in off hand, right clicking places block B
            // we've already checked above ^ and the main hand can't possible have an acceptablethrowawayitem
            // so we need to select in the main hand something that doesn't right click
            // so not a shovel, not a hoe, not a block, etc
            for (int i = 0; i < 9; i++) {
                ItemStack item = inv.get(i);
                if (item.isEmpty() || item.getItem().components().has(DataComponents.TOOL)) {
                    if (select) {
                        p.getInventory().setSelectedSlot(i);
                    }
                    return true;
                }
            }
        }

        if (allowInventory) {
            for (int i = 9; i < 36; i++) {
                if (desired.test(inv.get(i))) {
                    if (select) {
                        OptionalInt slot = bringToHotbar(i);
                        if (slot.isPresent()) {
                            p.getInventory().setSelectedSlot(slot.getAsInt());
                        } else {
                            selectNothingToPlace();
                        }
                    }
                    return true;
                }
            }
        }

        return false;
    }
}
