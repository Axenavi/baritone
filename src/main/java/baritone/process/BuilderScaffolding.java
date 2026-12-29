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
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.*;
import baritone.api.utils.Rotation;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.MovementHelper;
import baritone.utils.BlockStateInterface;
import baritone.utils.PathingCommandContext;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.PushReaction;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;

/**
 * Remembers what the builder placed outside of the schematic just to get somewhere, and takes it away again afterwards.
 * <p>
 * Nothing but those blocks gets broken while doing that, not even to get to them. The one exception is a block of the build
 * that we're standing on with a pillar right below it, see {@link #climbDown}.
 */
final class BuilderScaffolding implements Helper {

    /**
     * Each round only deals with what the ones before it couldn't get. The first one only breaks what's at our level or
     * higher, so we take pillars down from the top while standing on them instead of leaving ourselves stuck on a roof.
     */
    private enum Round {
        LEVEL(false, false),
        CLIMB_DOWN(false, false),
        LEVEL_AFTER_CLIMBING_DOWN(false, false),
        FROM_ABOVE(true, false),
        PLACING(true, true),
        LEVEL_AFTER_PLACING(false, false),
        FROM_ABOVE_AFTER_PLACING(true, false),
        PLACING_AGAIN(true, true), // what we placed in the first one can be out of reach now
        LEVEL_AT_LAST(false, false),
        FROM_ABOVE_AT_LAST(true, false);

        private final boolean fromAbove;
        private final boolean place;

        Round(boolean fromAbove, boolean place) {
            this.fromAbove = fromAbove;
            this.place = place;
        }
    }

    private static final int STALLED_TICKS = 20;
    private static final int NO_PROGRESS_TICKS = 1200; // passes three times as fast when we're already close
    private static final int CLIMB_DOWN_TICKS = 600;
    private static final int COLLECT_TICKS = 600;
    private static final int COLLECT_RADIUS = 16;

    private final Baritone baritone;
    private final IPlayerContext ctx;

    private final Map<BetterBlockPos, Block> placed = new HashMap<>();
    private final Set<BetterBlockPos> skipped = new HashSet<>(); // until the next round
    private final Set<BetterBlockPos> placedThisRound = new HashSet<>();
    private Round round; // null if we're not cleaning up
    private int placedInCleanUp;
    private int maxPlacedInCleanUp;
    private int stalledTicks;
    private int ticksWithoutProgress;
    private boolean hadGoal;
    private BetterBlockPos hatch; // the block of the build that we're going through
    private BlockState hatchState;
    private int hatchTicks;
    private boolean reusing; // the build isn't done, we only need the blocks for somewhere else
    private int ticksCollecting;

    BuilderScaffolding(Baritone baritone) {
        this.baritone = baritone;
        this.ctx = baritone.getPlayerContext();
    }

    void placed(BlockPos pos, Block block) {
        placed.put(new BetterBlockPos(pos), block);
        if (round != null) {
            placedInCleanUp++;
            placedThisRound.add(new BetterBlockPos(pos));
        }
    }

    void forget(BlockPos pos) {
        placed.remove(new BetterBlockPos(pos));
    }

    void clear() {
        placed.clear();
        skipped.clear();
        placedThisRound.clear();
        round = null;
        hatch = null;
        reusing = false;
        ticksCollecting = 0;
    }

    int count() {
        return placed.size();
    }

    boolean isCleaningUp() {
        return round != null;
    }

    /**
     * Somebody else might want to put the same kind of block there later, so stop thinking of it as ours once it's gone
     */
    void removeMissing(BlockStateInterface bsi) {
        placed.entrySet().removeIf(entry -> {
            BetterBlockPos pos = entry.getKey();
            return bsi.worldContainsLoadedChunk(pos.x, pos.z) && bsi.get0(pos).getBlock() != entry.getValue();
        });
    }

    /**
     * @return false if there's nothing to clean up
     */
    boolean start(BlockStateInterface bsi) {
        return start(bsi, false);
    }

    /**
     * @param reuse take down what we can get to and pick it up, because we've run out of blocks to climb on
     */
    boolean start(BlockStateInterface bsi, boolean reuse) {
        removeMissing(bsi);
        if (placed.isEmpty()) {
            return false;
        }
        String amount = placed.size() + " scaffolding block" + (placed.size() == 1 ? "" : "s");
        logDirect(reuse ? "Ran out of blocks to climb on, taking down " + amount + " to use them again" : "Removing " + amount);
        reusing = reuse;
        ticksCollecting = 0;
        round = Round.LEVEL;
        skipped.clear();
        placedThisRound.clear();
        placedInCleanUp = 0;
        maxPlacedInCleanUp = 64 + placed.size();
        stalledTicks = 0;
        ticksWithoutProgress = 0;
        hadGoal = false;
        hatch = null;
        return true;
    }

    /**
     * @param breaking    whether we were busy breaking something in the last tick, that's slow without the right tool
     * @param partOfBuild whether a position belongs to the schematic
     * @return what to do next, or null when it's over
     */
    PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel, boolean breaking, Predicate<BlockPos> partOfBuild) {
        CleanUpContext context = new CleanUpContext(partOfBuild);
        BetterBlockPos feet = ctx.playerFeet();
        if (ticksCollecting > 0) {
            return collect(context, calcFailed && hadGoal);
        }
        long before = countOld();
        removeMissing(context.bsi);
        if (countOld() < before) {
            ticksWithoutProgress = 0;
        } else if (!breaking) {
            // we might be walking back and forth because there's no way to get all the way there
            ticksWithoutProgress += placed.keySet().stream().anyMatch(pos -> pos.distSqr(feet) <= 16 * 16) ? 3 : 1;
        }

        if (round == Round.CLIMB_DOWN) {
            PathingCommand command = climbDown(context, calcFailed && hadGoal, isSafeToCancel);
            if (command != null) {
                return command;
            }
            hatch = null;
            hadGoal = false;
            nextRound();
            context = new CleanUpContext(partOfBuild);
        }

        List<List<BetterBlockPos>> clusters = clusters(context);
        if ((calcFailed && hadGoal) || ticksWithoutProgress > NO_PROGRESS_TICKS || (round.place && placedInCleanUp > maxPlacedInCleanUp)) {
            clusters.forEach(skipped::addAll);
            clusters.clear();
        }
        while (clusters.isEmpty()) {
            boolean leftForLater = !skipped.isEmpty() || (round.place && placedThisRound.stream().anyMatch(placed::containsKey));
            if (reusing && (!leftForLater || Round.values()[round.ordinal() + 1].place)) {
                hadGoal = false;
                return collect(context, false);
            }
            if (!leftForLater || round.ordinal() == Round.values().length - 1) {
                finish();
                return null;
            }
            nextRound();
            if (round == Round.CLIMB_DOWN) {
                hadGoal = false;
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            context = new CleanUpContext(partOfBuild); // the last one might have been from a round with other rules
            clusters = clusters(context);
        }
        hadGoal = false;

        List<BetterBlockPos> targets = clusters.stream().flatMap(cluster -> highest(cluster).stream()).collect(Collectors.toList());
        if (isSafeToCancel && ctx.player().onGround()) {
            Optional<Pair<BetterBlockPos, Rotation>> toBreak = toBreakNearPlayer(targets, feet);
            if (toBreak.isPresent()) {
                stalledTicks = 0;
                breakBlock(context, toBreak.get().first(), toBreak.get().second());
                return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
            }
            // we're where we wanted to be, but there's something in the way
            boolean stalled = false;
            for (List<BetterBlockPos> cluster : clusters) {
                if (highest(cluster).stream().anyMatch(pos -> goal(pos).isInGoal(feet))) {
                    stalled = true;
                    if (stalledTicks >= STALLED_TICKS) {
                        skipped.addAll(cluster);
                    }
                }
            }
            if (stalled && stalledTicks >= STALLED_TICKS) {
                stalledTicks = 0;
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            stalledTicks = stalled ? stalledTicks + 1 : 0;
        }
        hadGoal = true;
        Goal goal = new GoalComposite(targets.stream().map(this::goal).toArray(Goal[]::new));
        return new PathingCommandContext(goal, PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH, context);
    }

    /**
     * @return what to do next, or null once we have everything that we can get
     */
    private PathingCommand collect(CleanUpContext context, boolean calcFailed) {
        List<Goal> drops = new ArrayList<>();
        boolean falling = false;
        for (Entity entity : ctx.entities()) {
            if (entity instanceof ItemEntity item && item.distanceToSqr(ctx.player()) <= COLLECT_RADIUS * COLLECT_RADIUS
                    && Baritone.settings().acceptableThrowawayItems.value.contains(item.getItem().getItem())
                    && ChestProcess.hasRoomFor(ctx.player().getInventory().getNonEquipmentItems(), item.getItem())) {
                if (item.onGround()) {
                    drops.add(new GoalBlock(new BetterBlockPos(item.getX(), item.getY() + 0.1, item.getZ())));
                } else {
                    falling = true;
                }
            }
        }
        if (calcFailed || ++ticksCollecting > COLLECT_TICKS || (drops.isEmpty() && !falling && ticksCollecting > STALLED_TICKS)) {
            // whatever is left of it gets removed at the end
            round = null;
            hatch = null;
            skipped.clear();
            placedThisRound.clear();
            reusing = false;
            ticksCollecting = 0;
            return null;
        }
        hadGoal = !drops.isEmpty();
        if (!hadGoal) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        return new PathingCommandContext(new GoalComposite(drops.toArray(new Goal[0])), PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH, context);
    }

    private long countOld() {
        return placed.keySet().stream().filter(pos -> !placedThisRound.contains(pos)).count();
    }

    private void nextRound() {
        round = Round.values()[round.ordinal() + 1];
        skipped.clear();
        placedThisRound.clear();
        ticksWithoutProgress = 0;
    }

    /**
     * When something high up is done we're standing on top of it, and the pillar that got us there is below it. There's no
     * way down without getting hurt, so go through the build: break the block above the pillar, dig down until there's
     * enough space, and put it back from below.
     *
     * @return what to do next, or null if we're done with this or if it's not possible
     */
    private PathingCommand climbDown(CleanUpContext context, boolean calcFailed, boolean isSafeToCancel) {
        BetterBlockPos feet = ctx.playerFeet();
        if (hatch == null) {
            hatch = placed.keySet().stream()
                    .map(BetterBlockPos::above)
                    .filter(pos -> pos.y < feet.y && canBeHatch(context, pos))
                    .min(Comparator.comparingDouble(pos -> pos.distSqr(feet)))
                    .orElse(null);
            if (hatch == null) {
                return null;
            }
            hatchState = context.get(hatch);
            hatchTicks = 0;
        }
        boolean open = context.get(hatch).getBlock() instanceof AirBlock;
        if (calcFailed || ++hatchTicks > CLIMB_DOWN_TICKS) {
            return null; // if it's still open then the builder is going to notice
        }
        BetterBlockPos bottom = hatch.below(2);
        if (!open && feet.y < hatch.y) {
            return null; // it's back where it was
        }
        if (open && feet.equals(bottom) && ctx.player().onGround() && isSafeToCancel) {
            hadGoal = false;
            baritone.getBuilderProcess().placeFromHere(hatchState, hatch, context.bsi);
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        hadGoal = true;
        context.scaffolding.add(BlockPos.asLong(hatch.x, hatch.y, hatch.z));
        return new PathingCommandContext(new GoalBlock(bottom), PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH, context);
    }

    private boolean canBeHatch(CleanUpContext context, BetterBlockPos pos) {
        BlockState state = context.get(pos);
        // only what's guaranteed to come out the same when we put it back
        if (!context.partOfBuild.test(pos) || !state.getProperties().isEmpty() || state.hasBlockEntity() || state.getBlock() instanceof FallingBlock || !state.isCollisionShapeFullBlock(ctx.world(), pos)) {
            return false;
        }
        boolean haveAnother = false;
        for (int i = 0; i < 9; i++) {
            Item item = ctx.player().getInventory().getNonEquipmentItems().get(i).getItem();
            haveAnother |= item instanceof BlockItem && ((BlockItem) item).getBlock() == state.getBlock();
        }
        if (!haveAnother || !canRemove(context, pos)) {
            return false;
        }
        // we need to fit below it
        if (!placed.containsKey(pos.below(2)) || !canRemove(context, pos.below()) || !canRemove(context, pos.below(2)) || !MovementHelper.canWalkOn(context, pos.x, pos.y - 3, pos.z)) {
            return false;
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BetterBlockPos next = pos.relative(side);
            if (context.get(next).isCollisionShapeFullBlock(ctx.world(), next)) {
                return true; // something to place it against
            }
        }
        return false;
    }

    private void finish() {
        if (!placed.isEmpty()) {
            logDirect("Couldn't remove " + placed.size() + " scaffolding block" + (placed.size() == 1 ? "" : "s") + ":");
            logDirect(placed.keySet().stream()
                    .limit(10)
                    .map(pos -> String.format("%s %s %s", SettingsUtil.maybeCensor(pos.x), SettingsUtil.maybeCensor(pos.y), SettingsUtil.maybeCensor(pos.z)))
                    .collect(Collectors.joining("\n")));
        }
        clear();
    }

    private Goal goal(BetterBlockPos pos) {
        // from further below we might not see it, but if that's the case we'll get another try with placing
        return new GoalRemove(pos, round.place ? 2 : 4, round.fromAbove);
    }

    private Optional<Pair<BetterBlockPos, Rotation>> toBreakNearPlayer(List<BetterBlockPos> targets, BetterBlockPos feet) {
        BetterBlockPos supportedBy = baritone.getPathingBehavior().pathStart().below();
        double reach = ctx.playerController().getBlockReachDistance();
        return targets.stream()
                .filter(pos -> pos.distSqr(feet) <= (reach + 2) * (reach + 2))
                .filter(pos -> round.fromAbove || pos.y >= feet.y)
                .filter(pos -> !pos.equals(feet.below()) && !pos.equals(supportedBy))
                .sorted(Comparator.comparingDouble(pos -> pos.distSqr(feet)))
                .map(pos -> new Pair<>(pos, RotationUtils.reachable(ctx, pos, reach)))
                .filter(pair -> pair.second().isPresent())
                .map(pair -> new Pair<>(pair.first(), pair.second().get()))
                .findFirst();
    }

    private void breakBlock(CalculationContext context, BetterBlockPos pos, Rotation rot) {
        baritone.getLookBehavior().updateTarget(rot, true);
        MovementHelper.switchToBestToolFor(ctx, context.get(pos));
        if (ctx.player().isCrouching() || ctx.player().isShiftKeyDown()) {
            // it might only be visible while sneaking, same as in BuilderProcess
            baritone.getInputOverrideHandler().setInputForceState(Input.SNEAK, true);
        }
        if (ctx.isLookingAt(pos) || ctx.playerRotations().isReallyCloseTo(rot)) {
            baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, true);
        }
    }

    private List<List<BetterBlockPos>> clusters(CalculationContext context) {
        Set<BetterBlockPos> removable = new HashSet<>();
        for (BetterBlockPos pos : placed.keySet()) {
            if (round.place && placedThisRound.contains(pos)) {
                continue; // we need that to get to the others
            }
            if (!skipped.contains(pos) && canRemove(context, pos)) {
                removable.add(pos);
            }
        }
        return clusters(removable);
    }

    /**
     * Split into groups of blocks that touch each other, at least by a corner
     */
    static List<List<BetterBlockPos>> clusters(Set<BetterBlockPos> positions) {
        List<List<BetterBlockPos>> clusters = new ArrayList<>();
        Set<BetterBlockPos> left = new HashSet<>(positions);
        for (BetterBlockPos start : positions) {
            if (!left.remove(start)) {
                continue;
            }
            List<BetterBlockPos> cluster = new ArrayList<>();
            cluster.add(start);
            for (int i = 0; i < cluster.size(); i++) { // grows while we're going through it
                BetterBlockPos pos = cluster.get(i);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            BetterBlockPos next = new BetterBlockPos(pos.x + dx, pos.y + dy, pos.z + dz);
                            if (left.remove(next)) {
                                cluster.add(next);
                            }
                        }
                    }
                }
            }
            clusters.add(cluster);
        }
        return clusters;
    }

    /**
     * The rest of the cluster is how we get up there, so that has to wait
     */
    static List<BetterBlockPos> highest(List<BetterBlockPos> cluster) {
        int y = cluster.stream().mapToInt(pos -> pos.y).max().orElse(0);
        return cluster.stream().filter(pos -> pos.y == y).collect(Collectors.toList());
    }

    private static boolean canRemove(CalculationContext context, BetterBlockPos pos) {
        BlockState state = context.get(pos);
        if (!context.allowBreak && !context.allowBreakAnyway.contains(state.getBlock())) {
            return false;
        }
        if (MovementHelper.avoidBreaking(context.bsi, pos.x, pos.y, pos.z, state)) {
            return false; // there's water or lava behind it, for example
        }
        for (Direction side : Direction.values()) {
            if (needs(context.get(pos.relative(side)), side)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a block would fall down or pop off without the scaffolding next to it. This would rather be wrong and leave
     * some scaffolding than break something.
     *
     * @param side where the block is, as seen from the scaffolding
     */
    private static boolean needs(BlockState state, Direction side) {
        Block block = state.getBlock();
        if (block instanceof AirBlock || block instanceof LiquidBlock || block instanceof LeavesBlock) {
            return false;
        }
        if (side == Direction.UP && block instanceof FallingBlock) {
            return true;
        }
        if (state.canBeReplaced() || (state.getPistonPushReaction() != PushReaction.POPPED && !(block instanceof BaseRailBlock) && !(block instanceof SignBlock))) {
            return false; // it doesn't need anything to hold on to
        }
        if (side == Direction.UP) {
            // these only hold on to what's behind them
            return !(block instanceof WallTorchBlock) && !(block instanceof WallSignBlock) && !(block instanceof LadderBlock);
        }
        if (block instanceof DoorBlock || block instanceof BedBlock) {
            return false; // these stand on something, no matter which way they face
        }
        if (block instanceof MultifaceBlock || block instanceof VineBlock) {
            return true;
        }
        if (side == Direction.DOWN) {
            return state.getOptionalValue(BlockStateProperties.HANGING).orElse(false)
                    || state.getOptionalValue(BlockStateProperties.ATTACH_FACE).orElse(AttachFace.FLOOR) == AttachFace.CEILING
                    || block instanceof CeilingHangingSignBlock
                    || block instanceof SporeBlossomBlock;
        }
        return state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING).orElse(null) == side
                && state.getOptionalValue(BlockStateProperties.ATTACH_FACE).orElse(AttachFace.WALL) == AttachFace.WALL;
    }

    static final class GoalRemove extends GoalGetToBlock {

        private final int fromBelow;
        private final boolean fromAbove;

        GoalRemove(BlockPos pos, int fromBelow, boolean fromAbove) {
            super(pos);
            this.fromBelow = fromBelow;
            this.fromAbove = fromAbove;
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            int sideways = Math.abs(x - this.x) + Math.abs(z - this.z);
            // never on top of it, it's what we'd be standing on
            return sideways <= 1 && y >= this.y - fromBelow && y <= this.y + (fromAbove && sideways == 1 ? 1 : 0);
        }

        @Override
        public double heuristic(int x, int y, int z) {
            int yDiff = y - this.y;
            return GoalBlock.calculate(x - this.x, yDiff < 0 ? Math.min(0, yDiff + fromBelow) : yDiff, z - this.z);
        }

        @Override
        public boolean equals(Object o) {
            return super.equals(o) && fromBelow == ((GoalRemove) o).fromBelow && fromAbove == ((GoalRemove) o).fromAbove;
        }

        @Override
        public int hashCode() {
            return (super.hashCode() * 1636324009 + fromBelow) * 31 + (fromAbove ? 1 : 0);
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalRemove{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }
    }

    private final class CleanUpContext extends CalculationContext {

        private final LongOpenHashSet scaffolding = new LongOpenHashSet(); // a copy, because this gets used on another thread
        private final Predicate<BlockPos> partOfBuild;
        private final boolean place;

        private CleanUpContext(Predicate<BlockPos> partOfBuild) {
            super(BuilderScaffolding.this.baritone, true);
            placed.keySet().forEach(pos -> scaffolding.add(BlockPos.asLong(pos.x, pos.y, pos.z)));
            this.partOfBuild = partOfBuild;
            this.place = round.place;
        }

        @Override
        public double costOfPlacingAt(int x, int y, int z, BlockState current) {
            if (!place || partOfBuild.test(new BlockPos(x, y, z))) {
                return COST_INF;
            }
            return super.costOfPlacingAt(x, y, z, current);
        }

        @Override
        public double breakCostMultiplierAt(int x, int y, int z, BlockState current) {
            if (!scaffolding.contains(BlockPos.asLong(x, y, z)) || needsToStay(x, y, z)) {
                return COST_INF;
            }
            return super.breakCostMultiplierAt(x, y, z, current);
        }

        private boolean needsToStay(int x, int y, int z) {
            for (Direction side : Direction.values()) {
                if (needs(get(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ()), side)) {
                    return true;
                }
            }
            return false;
        }
    }
}
