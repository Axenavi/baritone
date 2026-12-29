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
import baritone.api.cache.IWaypoint;
import baritone.api.cache.IWorldData;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.BetterBlockPos;
import baritone.utils.BaritoneProcessHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;

import java.util.*;

/**
 * Walks back to where we died and picks up what's left
 */
public final class RecoverProcess extends BaritoneProcessHelper {

    private static final int RADIUS = 12;
    private static final int WAIT = 40;

    private BlockPos lastDeath;
    private IWorldData lastDeathIn;

    private BlockPos target; // null if we're not doing this
    private boolean arrived;
    private int ticksWithoutItems;
    private int itemsBefore;
    private final Set<UUID> ignored = new HashSet<>();

    public RecoverProcess(Baritone baritone) {
        super(baritone);
    }

    public void died() {
        lastDeath = ctx.playerFeet();
        lastDeathIn = baritone.getWorldProvider().getCurrentWorld();
    }

    /**
     * @return where we last died in this dimension
     */
    public Optional<BlockPos> lastDeath() {
        IWorldData world = baritone.getWorldProvider().getCurrentWorld();
        if (world == null) {
            return Optional.empty();
        }
        if (lastDeath != null && lastDeathIn == world) {
            return Optional.of(lastDeath);
        }
        return world.getWaypoints().getByTag(IWaypoint.Tag.DEATH).stream()
                .max(Comparator.comparingLong(IWaypoint::getCreationTimestamp))
                .map(IWaypoint::getLocation);
    }

    /**
     * @return whether we last died in a different dimension
     */
    public boolean diedElsewhere() {
        return lastDeath != null && lastDeathIn != baritone.getWorldProvider().getCurrentWorld();
    }

    public void recover(BlockPos pos) {
        onLostControl();
        target = pos;
        itemsBefore = countItems();
    }

    @Override
    public boolean isActive() {
        return target != null;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (!arrived) {
            if (calcFailed) {
                logDirect("Can't get to where you died");
                onLostControl();
                return null;
            }
            arrived = target.distSqr(ctx.playerFeet()) <= 4 * 4;
            if (!arrived) {
                return new PathingCommand(new GoalNear(target, 3), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
            }
        }
        List<ItemEntity> items = new ArrayList<>();
        for (Entity entity : ctx.entities()) {
            if (entity instanceof ItemEntity item && !ignored.contains(item.getUUID()) && item.blockPosition().distSqr(target) <= RADIUS * RADIUS
                    && ChestProcess.hasRoomFor(ctx.player().getInventory().getNonEquipmentItems(), item.getItem())) {
                items.add(item);
            }
        }
        if (calcFailed) {
            items.forEach(item -> ignored.add(item.getUUID()));
            items.clear();
        }
        if (!items.isEmpty()) {
            ticksWithoutItems = 0;
            return new PathingCommand(new GoalComposite(items.stream()
                    .map(item -> new GoalBlock(new BetterBlockPos(item.position().x, item.position().y + 0.1, item.position().z)))
                    .toArray(Goal[]::new)), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
        }
        if (++ticksWithoutItems < WAIT) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL); // they might not have been sent to us yet
        }
        int found = countItems() - itemsBefore;
        logDirect(found > 0 ? "Got " + found + " items back" : "There was nothing left where you died");
        onLostControl();
        return null;
    }

    private int countItems() {
        return ctx.player().getInventory().getNonEquipmentItems().stream().mapToInt(stack -> stack.isEmpty() ? 0 : stack.getCount()).sum();
    }

    @Override
    public void onLostControl() {
        target = null;
        arrived = false;
        ticksWithoutItems = 0;
        ignored.clear();
    }

    @Override
    public String displayName0() {
        return arrived ? "Picking up what you lost" : "Going back to where you died";
    }
}
