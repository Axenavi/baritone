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
import baritone.api.BaritoneAPI;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.*;
import baritone.api.utils.Rotation;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.MovementHelper;
import baritone.utils.BaritoneProcessHelper;
import baritone.utils.BlockStateInterface;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Chops whole trees, picks up what they drop and plants new ones
 */
public final class TreeProcess extends BaritoneProcessHelper {

    private static final int MAX_LOGS = 1024;
    private static final int SCAN_INTERVAL = 100;
    private static final int MAX_REPLANTS = 2;
    private static final int PICK_UP_RADIUS = 20;
    private static final int WAIT_FOR_SAPLINGS = 600; // until then most of the leaves are gone
    private static final int[] FROM_BELOW = {5, 1}; // if we can't see it from far below, go closer

    private final BuilderScaffolding scaffolding;

    private boolean active;
    private Block type; // null for all of them
    private int range;
    private boolean keepGoing;
    private BlockPos center;
    private Map<Item, Integer> itemsBefore;

    private volatile List<BlockPos> locations;
    private volatile int scan; // so that an old one doesn't answer a new question
    private int ticksSinceScan;
    private Set<BlockPos> tree; // null if we're between two of them
    private Block treeBlock;
    private Map<BlockPos, Integer> stalled;
    private int stalledTicks;
    private boolean breaking;
    private final Set<BlockPos> ignored = new HashSet<>(); // part of a house, or we couldn't get there
    private final Set<UUID> ignoredItems = new HashSet<>();
    private final Map<BlockPos, Block> toPlant = new LinkedHashMap<>();
    private final Map<BlockPos, Block> planted = new HashMap<>();
    private final Map<BlockPos, Integer> replanted = new HashMap<>();
    private int ticksPlanting;
    private int idleTicks;
    private int chopped;

    public TreeProcess(Baritone baritone) {
        super(baritone);
        scaffolding = new BuilderScaffolding(baritone);
    }

    /**
     * @param type      the kind of log, or null
     * @param range     how far from here, 0 for no limit
     * @param keepGoing wait for the new ones to grow when there are none left
     */
    public void chop(Block type, int range, boolean keepGoing) {
        onLostControl();
        this.type = type;
        this.range = range;
        this.keepGoing = keepGoing;
        center = ctx.playerFeet();
        itemsBefore = ChestProcess.count(ctx.player().getInventory().getNonEquipmentItems());
        active = true;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    public void onBlockPlaced(BlockPos pos, Block block) {
        if (active && !toPlant.containsValue(block)) {
            scaffolding.placed(pos, block);
        }
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        baritone.getInputOverrideHandler().clearAllKeys();
        boolean wasBreaking = breaking;
        breaking = false;
        if (tree != null) {
            tree.removeIf(pos -> ctx.world().isLoaded(pos) && ctx.world().getBlockState(pos).getBlock() != treeBlock);
            if (calcFailed && !tree.isEmpty()) {
                logDirect("Can't get to " + tree.size() + " logs. Blocks to climb with might help");
                ignored.addAll(tree);
                tree.clear();
            }
            if (!tree.isEmpty()) {
                return chopTree(isSafeToCancel);
            }
            tree = null;
            chopped++;
            calcFailed = false;
            scaffolding.start(new BlockStateInterface(ctx));
        }
        if (scaffolding.isCleaningUp()) {
            PathingCommand command = scaffolding.onTick(calcFailed, isSafeToCancel, wasBreaking, pos -> false);
            if (command != null) {
                breaking = baritone.getInputOverrideHandler().isInputForcedDown(Input.CLICK_LEFT);
                return command;
            }
            calcFailed = false;
        }
        updatePlants();
        if (startDropOff()) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        if (isSafeToCancel && plant()) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        List<ItemEntity> drops = drops();
        if (calcFailed) {
            // it's not that important
            drops.forEach(item -> ignoredItems.add(item.getUUID()));
            drops.clear();
            toPlant.keySet().removeIf(this::canPlant);
        }
        List<Goal> goals = new ArrayList<>();
        // +0.1 because it might lie on something that isn't quite as high as a block
        drops.forEach(item -> goals.add(new GoalBlock(new BetterBlockPos(item.position().x, item.position().y + 0.1, item.position().z))));
        toPlant.keySet().stream().filter(this::canPlant).forEach(pos -> goals.add(new GoalGetToBlock(pos)));
        if (!goals.isEmpty()) {
            idleTicks = 0;
            return new PathingCommand(new GoalComposite(goals.toArray(new Goal[0])), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
        }
        if (scaffolding.count() > 0 && scaffolding.start(new BlockStateInterface(ctx))) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE); // from picking things up
        }
        if (isFull()) {
            return finish("The inventory is full");
        }
        return findTree();
    }

    private PathingCommand findTree() {
        if (locations == null || ticksSinceScan++ > SCAN_INTERVAL) {
            ticksSinceScan = 0;
            int current = ++scan;
            List<Block> logs = new ArrayList<>();
            if (type != null) {
                logs.add(type);
            } else {
                BuiltInRegistries.BLOCK.stream().filter(block -> saplingFor(block) != null).forEach(logs::add);
            }
            Baritone.getExecutor().execute(() -> {
                List<BlockPos> found = BaritoneAPI.getProvider().getWorldScanner().scanChunkRadius(ctx, logs, 2048, 10, 10);
                if (scan == current) {
                    locations = found;
                }
            });
        }
        if (locations == null) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        BlockPos feet = ctx.playerFeet();
        List<BlockPos> nearest = locations.stream()
                .filter(pos -> range == 0 || pos.distSqr(center) <= range * range)
                .filter(pos -> !ignored.contains(pos))
                .filter(pos -> saplingFor(ctx.world().getBlockState(pos).getBlock()) != null)
                .sorted(Comparator.comparingDouble(pos -> pos.distSqr(feet)))
                .collect(Collectors.toList());
        for (BlockPos pos : nearest) {
            if (ignored.contains(pos)) {
                continue;
            }
            Block log = ctx.world().getBlockState(pos).getBlock();
            Set<BlockPos> logs = connected(pos, p -> ctx.world().getBlockState(p).getBlock() == log);
            if (!isNatural(logs, ctx.world()::getBlockState)) {
                ignored.addAll(logs);
                continue;
            }
            tree = logs;
            treeBlock = log;
            stalled = new HashMap<>();
            stalledTicks = 0;
            idleTicks = 0;
            Block sapling = saplingFor(log);
            for (BlockPos base : logs) {
                if (!logs.contains(base.below()) && sapling.defaultBlockState().canSurvive(ctx.world(), base)) {
                    toPlant.put(base, sapling);
                }
            }
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        idleTicks++;
        if (keepGoing && !planted.isEmpty()) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if ((!toPlant.isEmpty() || dropsAnywhere().anyMatch(this::isOnLeaves)) && idleTicks < WAIT_FOR_SAPLINGS || idleTicks < 40) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL); // something might still fall down
        }
        return finish(chopped == 0 ? "No trees here" : "No trees left");
    }

    private PathingCommand finish(String why) {
        logDirect(why + (chopped > 0 ? ", chopped " + chopped + (chopped == 1 ? " tree" : " trees") : "")
                + (toPlant.isEmpty() ? "" : ". There weren't enough saplings for " + toPlant.size() + (toPlant.size() == 1 ? " spot" : " spots")));
        onLostControl();
        return null;
    }

    private PathingCommand chopTree(boolean isSafeToCancel) {
        BetterBlockPos feet = ctx.playerFeet();
        double reach = ctx.playerController().getBlockReachDistance();
        if (isSafeToCancel && ctx.player().onGround()) {
            List<BlockPos> near = tree.stream()
                    .filter(pos -> pos.distSqr(feet) <= (reach + 2) * (reach + 2))
                    .filter(pos -> tree.size() == 1 || !pos.equals(feet.below()))
                    .sorted(Comparator.<BlockPos>comparingInt(BlockPos::getY).thenComparingDouble(pos -> pos.distSqr(feet)))
                    .collect(Collectors.toList());
            for (BlockPos pos : near) {
                Optional<Rotation> rotation = RotationUtils.reachable(ctx, pos, reach);
                if (rotation.isPresent()) {
                    stalledTicks = 0;
                    breaking = true;
                    baritone.getLookBehavior().updateTarget(rotation.get(), true);
                    MovementHelper.switchToBestToolFor(ctx, ctx.world().getBlockState(pos));
                    if (ctx.isLookingAt(pos)) {
                        baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, true);
                    }
                    return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
                }
            }
        }
        int lowest = tree.stream().mapToInt(BlockPos::getY).min().orElse(0);
        List<BlockPos> next = tree.stream().filter(pos -> pos.getY() <= lowest + 3).collect(Collectors.toList());
        List<BlockPos> here = next.stream().filter(pos -> goal(pos).isInGoal(feet)).collect(Collectors.toList());
        if (here.isEmpty()) {
            stalledTicks = 0;
        } else if (++stalledTicks > 20) {
            stalledTicks = 0;
            for (BlockPos pos : here) {
                if (stalled.merge(pos, 1, Integer::sum) >= FROM_BELOW.length) {
                    tree.remove(pos);
                    ignored.add(pos);
                }
            }
        }
        return new PathingCommand(new GoalComposite(next.stream().map(this::goal).toArray(Goal[]::new)), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    private Goal goal(BlockPos log) {
        return new BuilderScaffolding.GoalRemove(log, FROM_BELOW[Math.min(stalled.getOrDefault(log, 0), FROM_BELOW.length - 1)], true);
    }

    private void updatePlants() {
        toPlant.entrySet().removeIf(entry -> {
            if (ctx.world().isLoaded(entry.getKey()) && ctx.world().getBlockState(entry.getKey()).getBlock() == entry.getValue()) {
                planted.put(entry.getKey(), entry.getValue());
                ticksPlanting = 0;
                return true;
            }
            return false;
        });
        planted.entrySet().removeIf(entry -> {
            BlockPos pos = entry.getKey();
            if (!ctx.world().isLoaded(pos) || ctx.world().getBlockState(pos).getBlock() == entry.getValue()) {
                return false;
            }
            if (ctx.world().getBlockState(pos).canBeReplaced() && replanted.merge(pos, 1, Integer::sum) <= MAX_REPLANTS) {
                toPlant.put(pos, entry.getValue()); // it didn't grow, something knocked it over
            }
            return true;
        });
    }

    private boolean canPlant(BlockPos pos) {
        Block sapling = toPlant.get(pos);
        return ctx.world().isLoaded(pos)
                && ctx.world().getBlockState(pos).canBeReplaced()
                && sapling.defaultBlockState().canSurvive(ctx.world(), pos)
                && baritone.getInventoryBehavior().throwaway(false, stack -> stack.is(sapling.asItem()));
    }

    /**
     * @return whether we're busy with it
     */
    private boolean plant() {
        double reach = ctx.playerController().getBlockReachDistance();
        for (BlockPos pos : toPlant.keySet()) {
            if (pos.distSqr(ctx.playerFeet()) > reach * reach || !canPlant(pos)) {
                continue;
            }
            BlockPos ground = pos.below();
            Optional<Rotation> rotation = RotationUtils.reachableOffset(ctx, ground, new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5), reach, false);
            if (!rotation.isPresent()) {
                continue;
            }
            HitResult hit = RayTraceUtils.rayTraceTowards(ctx.player(), rotation.get(), reach);
            if (!(hit instanceof BlockHitResult) || ((BlockHitResult) hit).getDirection() != Direction.UP) {
                continue;
            }
            if (++ticksPlanting > 100) {
                ticksPlanting = 0;
                toPlant.remove(pos); // someone doesn't want us to
                return true;
            }
            Item sapling = toPlant.get(pos).asItem();
            baritone.getInventoryBehavior().throwaway(true, stack -> stack.is(sapling));
            baritone.getLookBehavior().updateTarget(rotation.get(), true);
            if (ctx.isLookingAt(ground) && ctx.player().getMainHandItem().is(sapling)) {
                baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
            }
            return true;
        }
        return false;
    }

    private List<ItemEntity> drops() {
        return dropsAnywhere().filter(item -> item.onGround() && !isOnLeaves(item)).collect(Collectors.toList());
    }

    private Stream<ItemEntity> dropsAnywhere() {
        List<ItemEntity> drops = new ArrayList<>();
        for (Entity entity : ctx.entities()) {
            if (entity instanceof ItemEntity item && !ignoredItems.contains(item.getUUID())
                    && item.distanceToSqr(ctx.player()) <= PICK_UP_RADIUS * PICK_UP_RADIUS
                    && isFromTree(item.getItem()) && ChestProcess.hasRoomFor(ctx.player().getInventory().getNonEquipmentItems(), item.getItem())) {
                drops.add(item);
            }
        }
        return drops.stream();
    }

    /**
     * The leaves are going to be gone soon, so it comes down by itself and there's no need to climb up there
     */
    private boolean isOnLeaves(ItemEntity item) {
        // it can lie on the edge of one, so what's right below the middle isn't enough
        return BlockPos.betweenClosedStream(item.getBoundingBox().move(0, -0.1, 0))
                .map(ctx.world()::getBlockState)
                .anyMatch(below -> below.getBlock() instanceof LeavesBlock && !below.getValue(LeavesBlock.PERSISTENT));
    }

    private boolean isFromTree(ItemStack stack) {
        return stack.is(ItemTags.LOGS) || stack.is(ItemTags.SAPLINGS) || stack.is(Items.APPLE) || toPlant.values().stream().anyMatch(sapling -> stack.is(sapling.asItem()));
    }

    private boolean isFull() {
        return ctx.player().getInventory().getNonEquipmentItems().stream().noneMatch(ItemStack::isEmpty);
    }

    private boolean startDropOff() {
        Map<Item, Integer> kept = ChestProcess.keepAtLeast(itemsBefore);
        BuiltInRegistries.BLOCK.stream().map(TreeProcess::saplingFor).filter(Objects::nonNull).forEach(sapling -> kept.merge(sapling.asItem(), 16, Math::max));
        return baritone.getChestProcess().dropOffIfFull(kept, this, () -> finish("The inventory is full and none of the marked chests took anything"));
    }

    /**
     * @return what grows into this kind of tree, null if it's not a log
     */
    static Block saplingFor(Block log) {
        return SAPLINGS.computeIfAbsent(log, block -> {
            String name = BuiltInRegistries.BLOCK.getKey(block).toString();
            return saplingNames(name).stream()
                    .map(BlockUtils::stringToBlockNullable)
                    .filter(Objects::nonNull)
                    .findFirst();
        }).orElse(null);
    }

    private static final Map<Block, Optional<Block>> SAPLINGS = new java.util.concurrent.ConcurrentHashMap<>();

    static List<String> saplingNames(String log) {
        for (String suffix : Arrays.asList("_log", "_stem")) {
            if (log.endsWith(suffix) && !log.contains("stripped_")) {
                String wood = log.substring(0, log.length() - suffix.length());
                return Arrays.asList(wood + "_sapling", wood + "_propagule", wood + "_fungus");
            }
        }
        return Collections.emptyList();
    }

    /**
     * @return the block itself and everything that touches it, including diagonally
     */
    static Set<BlockPos> connected(BlockPos start, Predicate<BlockPos> matches) {
        Set<BlockPos> result = new LinkedHashSet<>();
        Deque<BlockPos> next = new ArrayDeque<>();
        result.add(start.immutable());
        next.add(start.immutable());
        while (!next.isEmpty() && result.size() < MAX_LOGS) {
            BlockPos pos = next.poll();
            for (BlockPos near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
                if (!result.contains(near) && matches.test(near)) {
                    result.add(near.immutable());
                    next.add(near.immutable());
                }
            }
        }
        return result;
    }

    /**
     * Leaves that somebody put there are persistent, so a log cabin with a hedge isn't a tree
     */
    static boolean isNatural(Set<BlockPos> logs, Function<BlockPos, BlockState> world) {
        for (BlockPos log : logs) {
            for (Direction side : Direction.values()) {
                BlockState state = world.apply(log.relative(side));
                if (state.is(BlockTags.WART_BLOCKS) || state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void onLostControl() {
        active = false;
        scan++;
        locations = null;
        tree = null;
        treeBlock = null;
        stalled = null;
        itemsBefore = null;
        scaffolding.clear();
        ignored.clear();
        ignoredItems.clear();
        toPlant.clear();
        planted.clear();
        replanted.clear();
        ticksSinceScan = 0;
        ticksPlanting = 0;
        idleTicks = 0;
        chopped = 0;
        breaking = false;
    }

    @Override
    public String displayName0() {
        if (tree != null) {
            return "Chopping a tree, " + tree.size() + " logs left";
        }
        return scaffolding.isCleaningUp() ? "Removing scaffolding" : idleTicks > 40 ? "Waiting for trees to grow" : "Looking for trees";
    }
}
