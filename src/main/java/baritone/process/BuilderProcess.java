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
import baritone.api.process.IBuilderProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.cache.IWorldData;
import baritone.api.schematic.*;
import baritone.api.schematic.format.ISchematicFormat;
import baritone.api.utils.*;
import baritone.api.utils.Rotation;
import baritone.api.utils.input.Input;
import baritone.cache.WorldData;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.utils.BaritoneProcessHelper;
import baritone.utils.BlockStateInterface;
import baritone.utils.PathingCommandContext;
import baritone.utils.accessor.IBlockItem;
import baritone.utils.schematic.MapArtSchematic;
import baritone.utils.schematic.SchematicSystem;
import baritone.utils.schematic.SelectionSchematic;
import baritone.utils.schematic.litematica.LitematicaHelper;
import baritone.utils.schematic.schematica.SchematicaHelper;
import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;

public final class BuilderProcess extends BaritoneProcessHelper implements IBuilderProcess {

    private static final int MAX_TICKS_KEPT_FREE = 1200;

    private static final Set<Property<?>> ORIENTATION_PROPS =
            ImmutableSet.of(
                    RotatedPillarBlock.AXIS, HorizontalDirectionalBlock.FACING,
                    StairBlock.FACING, StairBlock.HALF, StairBlock.SHAPE,
                    PipeBlock.NORTH, PipeBlock.EAST, PipeBlock.SOUTH, PipeBlock.WEST, PipeBlock.UP,
                    TrapDoorBlock.OPEN, TrapDoorBlock.HALF
            );

    private HashSet<BetterBlockPos> incorrectPositions;
    private LongOpenHashSet observedCompleted; // positions that are completed even if they're out of render distance and we can't make sure right now
    private String name;
    private ISchematic realSchematic;
    private ISchematic schematic;
    private Vec3i origin;
    private int ticks;
    private boolean paused;
    private int layer;
    private int numRepeats;
    private List<BlockState> approxPlaceable;
    // only for blocks that we couldn't place from where their usual goal took us, normally because they'd face the wrong way
    private final Map<BetterBlockPos, Set<BetterBlockPos>> placesToStand = new HashMap<>();
    private final Map<BetterBlockPos, Set<BetterBlockPos>> triedStandingAt = new HashMap<>();
    private static final int MAX_SUPPORT_TICKS = 1200;
    private static final int MAX_TICKS_WITHOUT_PROGRESS = 3600;
    private BetterBlockPos support; // where we want a block for now so that we can place another one against it
    private BetterBlockPos supportFor;
    private BlockState supportState;
    private boolean supported;
    private int supportTicks;
    private final Map<BetterBlockPos, Integer> supportsTried = new HashMap<>();
    private int ticksWithoutProgress;
    private static final int MAX_TICKS_STANDING = 200;
    private static final int MAX_REUSES = 2;
    private static final int MAX_TICKS_STEPPING_BACK = 40;
    private static final int TICKS_UNTIL_WATER_SHOWS = 40;
    private int ticksStanding; // in the same place, without breaking or placing anything
    private BetterBlockPos standingAt;
    private int reuses; // of the scaffolding, since we last got something done
    private boolean tooClose; // we'd be in the way of what we want to place
    private int ticksSteppingBack;
    private int ticksUntilWaterShows;
    private final LongOpenHashSet correctBefore = new LongOpenHashSet(); // unlike observedCompleted, nothing gets removed from this
    private boolean lookAhead = true;
    private int stalledTicks;
    private int nextSlot;
    // where blocks that care about our direction can be placed from, and which point we'd be aiming at from there
    private final Map<BetterBlockPos, Map<BetterBlockPos, Vec3>> spots = new LinkedHashMap<>();
    private final Map<BetterBlockPos, Integer> ticksKeptFree = new HashMap<>();
    private LongOpenHashSet keepFree = new LongOpenHashSet(); // never modified, always replaced, since pathing uses it too
    private int ticksUntilRefresh;
    private final BuilderScaffolding scaffolding;
    private int cleanUps;
    public int stopAtHeight = 0;
    private BuildProgress progress; // null if we aren't building
    private boolean checkedMaterials;
    private Map<Item, Integer> itemsBefore; // what we had when we started
    private final Map<Block, Block> swaps = new LinkedHashMap<>();
    private BuildRecord lastBuild;
    private IWorldData lastBuildIn;
    private volatile boolean canAddWater;
    private volatile boolean repairing; // what was added to the build stays
    private final Map<BetterBlockPos, Integer> fixAttempts = new HashMap<>();
    private volatile LongOpenHashSet cannotFix = new LongOpenHashSet(); // never modified, always replaced
    private int ticksUntilFix;
    private int withoutWater; // how many blocks should have water in them but don't
    private int leftDry; // same, but there's nothing we can do about these
    private final Set<Item> notInChests = new HashSet<>(); // so that we don't go back and forth for nothing

    public BuilderProcess(Baritone baritone) {
        super(baritone);
        this.scaffolding = new BuilderScaffolding(baritone);
    }

    @Override
    public void build(String name, ISchematic schematic, Vec3i origin) {
        build(name, schematic, null, origin, BuildRecord.Options.fromSettings(swaps));
    }

    /**
     * @param file null if it didn't come from a file
     */
    private void build(String name, ISchematic schematic, File file, Vec3i origin, BuildRecord.Options options) {
        start(new BuildRecord(name, schematic, file, findCorner(schematic, origin), options), false);
    }

    static Vec3i findCorner(ISchematic schematic, Vec3i origin) {
        int x = origin.getX();
        int y = origin.getY();
        int z = origin.getZ();
        if (Baritone.settings().schematicOrientationX.value) {
            x += schematic.widthX();
        }
        if (Baritone.settings().schematicOrientationY.value) {
            y += schematic.heightY();
        }
        if (Baritone.settings().schematicOrientationZ.value) {
            z += schematic.lengthZ();
        }
        return new Vec3i(x, y, z);
    }

    /**
     * @param repair leave everything that was added to it
     */
    public void start(BuildRecord build, boolean repair) {
        ISchematic schematic = build.schematic();
        int y = build.origin().getY();
        this.name = build.name();
        this.realSchematic = null;
        boolean buildingSelectionSchematic = schematic instanceof SelectionSchematic;
        this.schematic = build.options().apply(schematic);
        this.origin = build.origin();
        if (!build.options().swaps().isEmpty() && !repair) {
            logDirect("Swapping " + describeSwaps(build.options().swaps()));
        }
        lastBuild = build;
        lastBuildIn = baritone.getWorldProvider().getCurrentWorld();
        if (build.file() != null && !repair) {
            try {
                build.save(lastBuildFile());
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        // TODO this preserves the old behavior, but maybe we should bake the setting value right here
        this.schematic = new MaskSchematic(this.schematic) {
            @Override
            public boolean partOfMask(int x, int y, int z, BlockState current) {
                // partOfMask is only called inside the schematic so desiredState is not null
                return !Baritone.settings().buildSkipBlocks.value.contains(this.desiredState(x, y, z, current, Collections.emptyList()).getBlock());
            }
        };
        this.paused = false;

        this.layer = Baritone.settings().startAtLayer.value;
        this.stopAtHeight = schematic.heightY();
        if (Baritone.settings().buildOnlySelection.value && buildingSelectionSchematic) {  // currently redundant but safer maybe
            if (baritone.getSelectionManager().getSelections().length == 0) {
                logDirect("Poor little kitten forgot to set a selection while BuildOnlySelection is true");
                this.stopAtHeight = 0;
            } else if (Baritone.settings().buildInLayers.value) {
                OptionalInt minim = Stream.of(baritone.getSelectionManager().getSelections()).mapToInt(sel -> sel.min().y).min();
                OptionalInt maxim = Stream.of(baritone.getSelectionManager().getSelections()).mapToInt(sel -> sel.max().y).max();
                if (minim.isPresent() && maxim.isPresent()) {
                    int startAtHeight = Baritone.settings().layerOrder.value ? y + schematic.heightY() - maxim.getAsInt() : minim.getAsInt() - y;
                    this.stopAtHeight = (Baritone.settings().layerOrder.value ? y + schematic.heightY() - minim.getAsInt() : maxim.getAsInt() - y) + 1;
                    this.layer = Math.max(this.layer, startAtHeight / Baritone.settings().layerHeight.value);  // startAtLayer or startAtHeight, whichever is highest
                    logDebug(String.format("Schematic starts at y=%s with height %s", y, schematic.heightY()));
                    logDebug(String.format("Selection starts at y=%s and ends at y=%s", minim.getAsInt(), maxim.getAsInt()));
                    logDebug(String.format("Considering relevant height %s - %s", startAtHeight, this.stopAtHeight));
                }
            }
        }

        this.numRepeats = 0;
        this.observedCompleted = new LongOpenHashSet();
        this.incorrectPositions = null;
        forgetPlacesToStand();
        scaffolding.clear();
        cleanUps = 0;
        progress = newProgress();
        checkedMaterials = false;
        itemsBefore = countInventory();
        notInChests.clear();
        repairing = repair;
        forgetFixes();
    }

    private Path lastBuildFile() {
        return ((WorldData) baritone.getWorldProvider().getCurrentWorld()).directory.resolve("lastbuild.txt");
    }

    /**
     * @return what was last built in this world, with its schematic loaded. Empty if there's nothing or if the file is gone
     */
    public Optional<BuildRecord> getLastBuild() {
        if (baritone.getWorldProvider().getCurrentWorld() == null) {
            return Optional.empty();
        }
        if (lastBuild != null && lastBuildIn == baritone.getWorldProvider().getCurrentWorld()) {
            return Optional.of(lastBuild);
        }
        return BuildRecord.load(lastBuildFile(), Baritone.settings().buildSubstitutes.value)
                .flatMap(build -> load(build.file()).map(schematic -> new BuildRecord(build.name(), schematic, build.file(), build.origin(), build.options())));
    }

    /**
     * Compares a build with its schematic
     *
     * @return how many blocks are missing, how many are wrong, how many we can't see from here and how many have no water in them
     */
    public int[] compare(BuildRecord build) {
        ISchematic schematic = build.options().apply(build.schematic());
        BlockStateInterface bsi = new BlockStateInterface(ctx);
        List<BlockState> items = approxPlaceable(36);
        int[] result = new int[4];
        for (int y = 0; y < schematic.heightY(); y++) {
            for (int z = 0; z < schematic.lengthZ(); z++) {
                for (int x = 0; x < schematic.widthX(); x++) {
                    int blockX = x + build.origin().getX();
                    int blockY = y + build.origin().getY();
                    int blockZ = z + build.origin().getZ();
                    BlockState current = bsi.get0(blockX, blockY, blockZ);
                    if (!schematic.inSchematic(x, y, z, current)) {
                        continue;
                    }
                    BlockState desired = schematic.desiredState(x, y, z, current, items);
                    if (desired == null || desired.getBlock() instanceof AirBlock) {
                        continue;
                    }
                    if (!bsi.worldContainsLoadedChunk(blockX, blockZ)) {
                        result[2]++;
                    } else if (isDry(current, desired) && valid(current.setValue(BlockStateProperties.WATERLOGGED, true), desired)) {
                        result[3]++;
                    } else if (!valid(current, desired)) {
                        result[current.getBlock() instanceof AirBlock ? 0 : 1]++;
                    }
                }
            }
        }
        return result;
    }

    /**
     * What to use instead of what's in the schematic, from the next build on
     */
    public Map<Block, Block> getSwaps() {
        return swaps;
    }

    public static String describeSwaps(Map<Block, Block> swaps) {
        return swaps.entrySet().stream()
                .limit(4)
                .map(e -> BlockUtils.blockToString(e.getKey()) + " for " + BlockUtils.blockToString(e.getValue()))
                .collect(Collectors.joining(", ")) + (swaps.size() > 4 ? " and " + (swaps.size() - 4) + " more" : "");
    }

    private void forgetFixes() {
        fixAttempts.clear();
        cannotFix = new LongOpenHashSet();
        withoutWater = 0;
        leftDry = 0;
    }

    public void resume() {
        paused = false;
        forgetPlacesToStand();
        forgetFixes();
        notInChests.clear();
    }

    public void pause() {
        paused = true;
    }

    @Override
    public boolean isPaused() {
        return paused;
    }

    @Override
    public boolean build(String name, File schematic, Vec3i origin) {
        Optional<IStaticSchematic> parsed = load(schematic);
        parsed.ifPresent(schem -> build(name, applyMapArtAndSelection(origin, schem), schematic, origin, BuildRecord.Options.fromSettings(swaps)));
        return parsed.isPresent();
    }

    public static Optional<IStaticSchematic> load(File schematic) {
        Optional<ISchematicFormat> format = SchematicSystem.INSTANCE.getByFile(schematic);
        if (!format.isPresent()) {
            return Optional.empty();
        }
        try (FileInputStream in = new FileInputStream(schematic)) {
            return Optional.of(format.get().parse(in));
        } catch (Exception e) {
            e.printStackTrace();
            return Optional.empty();
        }
    }

    ISchematic applyMapArtAndSelection(Vec3i origin, IStaticSchematic parsed) {
        ISchematic schematic = parsed;
        if (Baritone.settings().mapArtMode.value) {
            schematic = new MapArtSchematic(parsed);
        }
        if (Baritone.settings().buildOnlySelection.value) {
            schematic = new SelectionSchematic(schematic, origin, baritone.getSelectionManager().getSelections());
        }
        return schematic;
    }

    @Override
    public void buildOpenSchematic() {
        if (SchematicaHelper.isSchematicaPresent()) {
            Optional<Pair<IStaticSchematic, BlockPos>> schematic = SchematicaHelper.getOpenSchematic();
            if (schematic.isPresent()) {
                IStaticSchematic raw = schematic.get().first();
                BlockPos origin = schematic.get().second();
                ISchematic schem = applyMapArtAndSelection(origin, raw);
                this.build(raw.toString(), schem, origin);
            } else {
                logDirect("No schematic currently open");
            }
        } else {
            logDirect("Schematica is not present");
        }
    }

    @Override
    public void buildOpenLitematic(int i) {
        if (LitematicaHelper.isLitematicaPresent()) {
            //if java.lang.NoSuchMethodError is thrown see comment in SchematicPlacementManager
            if (LitematicaHelper.hasLoadedSchematic(i)) {
                Pair<IStaticSchematic, Vec3i> schematic = LitematicaHelper.getSchematic(i);
                Vec3i correctedOrigin = schematic.second();
                ISchematic schematic2 = applyMapArtAndSelection(correctedOrigin, schematic.first());
                build(schematic.first().toString(), schematic2, correctedOrigin);
            } else {
                logDirect(String.format("List of placements has no entry %s", i + 1));
            }
        } else {
            logDirect("Litematica is not present");
        }
    }

    public void clearArea(BlockPos corner1, BlockPos corner2) {
        BlockPos origin = new BlockPos(Math.min(corner1.getX(), corner2.getX()), Math.min(corner1.getY(), corner2.getY()), Math.min(corner1.getZ(), corner2.getZ()));
        int widthX = Math.abs(corner1.getX() - corner2.getX()) + 1;
        int heightY = Math.abs(corner1.getY() - corner2.getY()) + 1;
        int lengthZ = Math.abs(corner1.getZ() - corner2.getZ()) + 1;
        build("clear area", new FillSchematic(widthX, heightY, lengthZ, Blocks.AIR.defaultBlockState()), origin);
    }

    @Override
    public List<BlockState> getApproxPlaceable() {
        return new ArrayList<>(approxPlaceable);
    }

    @Override
    public boolean isActive() {
        return schematic != null;
    }

    public BlockState placeAt(int x, int y, int z, BlockState current) {
        if (!isActive()) {
            return null;
        }
        if (!schematic.inSchematic(x - origin.getX(), y - origin.getY(), z - origin.getZ(), current)) {
            return null;
        }
        BlockState state = schematic.desiredState(x - origin.getX(), y - origin.getY(), z - origin.getZ(), current, this.approxPlaceable);
        if (state.getBlock() instanceof AirBlock) {
            return null;
        }
        if (dependsOnDirection(state) || TrickyBlocks.comesWithOtherBlock(state) || state.getOptionalValue(BlockStateProperties.AXIS).orElse(Direction.Axis.Y) != Direction.Axis.Y) {
            return null; // it'd come out wrong while climbing or bridging, and then we'd have to break it again
        }
        return state;
    }

    private Optional<Pair<BetterBlockPos, Rotation>> toBreakNearPlayer(BuilderCalculationContext bcc) {
        BetterBlockPos center = ctx.playerFeet();
        BetterBlockPos pathStart = baritone.getPathingBehavior().pathStart();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = Baritone.settings().breakFromAbove.value ? -1 : 0; dy <= 5; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    int x = center.x + dx;
                    int y = center.y + dy;
                    int z = center.z + dz;
                    if (dy == -1 && x == pathStart.x && z == pathStart.z) {
                        continue; // dont mine what we're supported by, but not directly standing on
                    }
                    BlockState desired = bcc.getSchematic(x, y, z, bcc.bsi.get0(x, y, z));
                    if (desired == null) {
                        continue; // irrelevant
                    }
                    BlockState curr = bcc.bsi.get0(x, y, z);
                    if (!(curr.getBlock() instanceof AirBlock) && !(curr.getBlock() == Blocks.WATER || curr.getBlock() == Blocks.LAVA) && !isCorrect(x, y, z, curr, desired) && fixFor(curr, desired) == null) {
                        BetterBlockPos pos = new BetterBlockPos(x, y, z);
                        Optional<Rotation> rot = RotationUtils.reachable(ctx, pos, ctx.playerController().getBlockReachDistance());
                        if (rot.isPresent()) {
                            return Optional.of(new Pair<>(pos, rot.get()));
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    public static class Placement {

        private final int hotbarSelection;
        private final BlockPos placeAgainst;
        private final Direction side;
        private final Rotation rot;
        private final Vec3 aim;
        private final boolean sneak;

        public Placement(int hotbarSelection, BlockPos placeAgainst, Direction side, Rotation rot, Vec3 aim, boolean sneak) {
            this.hotbarSelection = hotbarSelection;
            this.placeAgainst = placeAgainst;
            this.side = side;
            this.rot = rot;
            this.aim = aim;
            this.sneak = sneak;
        }
    }

    private Optional<Placement> searchForPlacables(BuilderCalculationContext bcc, List<BlockState> desirableOnHotbar) {
        BetterBlockPos center = ctx.playerFeet();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -5; dy <= 1; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    int x = center.x + dx;
                    int y = center.y + dy;
                    int z = center.z + dz;
                    BlockState desired = bcc.getSchematic(x, y, z, bcc.bsi.get0(x, y, z));
                    if (desired == null) {
                        continue; // irrelevant
                    }
                    BlockState curr = bcc.bsi.get0(x, y, z);
                    if (MovementHelper.isReplaceable(x, y, z, curr, bcc.bsi) && !isCorrect(x, y, z, curr, desired) && fixFor(curr, desired) == null) {
                        if (dy == 1 && bcc.bsi.get0(x, y + 1, z).getBlock() instanceof AirBlock) {
                            continue;
                        }
                        if (keepFree.contains(BlockPos.asLong(x, y, z))) {
                            continue;
                        }
                        desirableOnHotbar.add(desired);
                        Optional<Placement> opt = possibleToPlace(desired, x, y, z, bcc.bsi);
                        if (opt.isPresent()) {
                            if (areWeInTheWay(desired, x, y, z)) {
                                tooClose = true;
                                continue;
                            }
                            return opt;
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * We can be standing in one block and still stick out into the one next to it, and then nothing can be placed there
     */
    private boolean areWeInTheWay(BlockState desired, int x, int y, int z) {
        BetterBlockPos feet = ctx.playerFeet();
        if (x == feet.x && z == feet.z || desired.getCollisionShape(ctx.world(), new BlockPos(x, y, z)).isEmpty()) {
            return false;
        }
        return ctx.player().getBoundingBox().deflate(0.001).intersects(new AABB(x, y, z, x + 1, y + 1, z + 1));
    }

    private void stepBack() {
        BetterBlockPos feet = ctx.playerFeet();
        Rotation current = ctx.playerRotations();
        Rotation rotation = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), new Vec3(feet.x + 0.5, ctx.playerHead().y, feet.z + 0.5), current);
        baritone.getLookBehavior().updateTarget(rotation.withPitch(current.getPitch()), false);
        baritone.getInputOverrideHandler().setInputForceState(Input.SNEAK, true); // slowly, and not over an edge
        baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
    }

    public boolean placementPlausible(BlockPos pos, BlockState state) {
        VoxelShape voxelshape = state.getCollisionShape(ctx.world(), pos);
        return voxelshape.isEmpty() || ctx.world().isUnobstructed(null, voxelshape.move(pos.getX(), pos.getY(), pos.getZ()));
    }

    private Optional<Placement> possibleToPlace(BlockState toPlace, int x, int y, int z, BlockStateInterface bsi) {
        return possibleToPlace(toPlace, x, y, z, bsi, RayTraceUtils.inferSneakingEyePosition(ctx.player()), false);
    }

    private Optional<Placement> possibleToPlace(BlockState toPlace, int x, int y, int z, BlockStateInterface bsi, Vec3 eye, boolean alreadyPlausible) {
        // these two don't care which face we're placing against, but they were asked for every face
        // placementPlausible is an entity collision query, so that's up to six of those per position per tick
        // still only asked once we've found something solid to place against, like before
        boolean checkedPlaceable = alreadyPlausible;
        for (Direction against : Direction.values()) {
            BetterBlockPos placeAgainstPos = new BetterBlockPos(x, y, z).relative(against);
            BlockState placeAgainstState = bsi.get0(placeAgainstPos);
            if (MovementHelper.isReplaceable(placeAgainstPos.x, placeAgainstPos.y, placeAgainstPos.z, placeAgainstState, bsi)) {
                continue;
            }
            if (!checkedPlaceable) {
                BetterBlockPos pos = new BetterBlockPos(x, y, z);
                if (!toPlace.canSurvive(ctx.world(), pos) || !placementPlausible(pos, toPlace)) {
                    return Optional.empty();
                }
                checkedPlaceable = true;
            }
            VoxelShape shape = placeAgainstState.getShape(ctx.world(), placeAgainstPos);
            if (shape.isEmpty()) {
                continue;
            }
            boolean sneak = !TrickyBlocks.hasToBePlacedStanding(toPlace) || TrickyBlocks.reactsToClicks(placeAgainstState);
            Vec3 eyes = sneak ? eye : eye.add(0, ctx.player().getEyeHeight(Pose.STANDING) - ctx.player().getEyeHeight(Pose.CROUCHING), 0);
            AABB aabb = shape.bounds();
            for (Vec3 placementMultiplier : aabbSideMultipliers(against)) {
                double placeX = placeAgainstPos.x + aabb.minX * placementMultiplier.x + aabb.maxX * (1 - placementMultiplier.x);
                double placeY = placeAgainstPos.y + aabb.minY * placementMultiplier.y + aabb.maxY * (1 - placementMultiplier.y);
                double placeZ = placeAgainstPos.z + aabb.minZ * placementMultiplier.z + aabb.maxZ * (1 - placementMultiplier.z);
                Rotation rot = RotationUtils.calcRotationFromVec3d(eyes, new Vec3(placeX, placeY, placeZ), ctx.playerRotations());
                Rotation actualRot = baritone.getLookBehavior().getAimProcessor().peekRotation(rot);
                Vec3 end = eyes.add(RotationUtils.calcLookDirectionFromRotation(actualRot).scale(ctx.playerController().getBlockReachDistance()));
                HitResult result = ctx.world().clip(new ClipContext(eyes, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, ctx.player()));
                if (result != null && result.getType() == HitResult.Type.BLOCK && ((BlockHitResult) result).getBlockPos().equals(placeAgainstPos) && ((BlockHitResult) result).getDirection() == against.getOpposite()) {
                    OptionalInt hotbar = hasAnyItemThatWouldPlace(toPlace, result, actualRot, alreadyPlausible ? usablePlaceable().size() : 9, sneak);
                    if (hotbar.isPresent()) {
                        return Optional.of(new Placement(hotbar.getAsInt(), placeAgainstPos, against.getOpposite(), rot, result.getLocation(), sneak));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Called when baritone places a block, no matter which process wanted it
     */
    public void onBlockPlaced(BlockPos pos, Block block) {
        if (!isActive() || paused || (baritone.getPathingControlManager().mostRecentInControl().orElse(null) != this && !baritone.getChestProcess().isWorkingFor(this))) {
            return;
        }
        if (!partOfBuild(pos)) {
            scaffolding.placed(pos, block);
        } else {
            scaffolding.forget(pos);
            double eyeHeight = ctx.player().getEyeHeight(Pose.CROUCHING);
            spots.values().forEach(from -> from.entrySet().removeIf(spot -> isInTheWay(pos, spot.getKey(), eyeHeight, spot.getValue())));
        }
    }

    private boolean partOfBuild(BlockPos pos) {
        // what belongs to a different layer gets sorted out when we get to that layer
        return partOfBuild(realSchematic == null ? schematic : realSchematic, origin, pos);
    }

    private boolean partOfBuild(ISchematic schematic, Vec3i origin, BlockPos pos) {
        int x = pos.getX() - origin.getX();
        int y = pos.getY() - origin.getY();
        int z = pos.getZ() - origin.getZ();
        BlockState current = ctx.world().getBlockState(pos);
        if (!schematic.inSchematic(x, y, z, current)) {
            return false;
        }
        // whatever is in the empty space stays if we're only repairing it, so what we put there has to be removed separately
        return !repairing || !(schematic.desiredState(x, y, z, current, approxPlaceable).getBlock() instanceof AirBlock);
    }

    private void forgetPlacesToStand() {
        placesToStand.clear();
        triedStandingAt.clear();
        correctBefore.clear();
        lookAhead = true;
        stalledTicks = 0;
        spots.clear();
        forgetSupport();
        supportsTried.clear();
        ticksWithoutProgress = 0;
        ticksStanding = 0;
        standingAt = null;
        reuses = 0;
        ticksKeptFree.clear();
        keepFree = new LongOpenHashSet();
    }

    /**
     * Some blocks only come out right if they're placed from certain positions, and the rest of the build can end up being
     * in the way of all of those. So find out which blocks would take away the last one, and leave them out until the
     * block that needs it is there.
     */
    private void updateKeepFree(BuilderCalculationContext bcc) {
        BetterBlockPos feet = ctx.playerFeet();
        spots.keySet().retainAll(incorrectPositions);
        int left = 2; // that's a lot of raytracing for a single tick
        for (BetterBlockPos pos : incorrectPositions) {
            if (left == 0) {
                break;
            }
            if (pos.distSqr(feet) <= 64 && !spots.containsKey(pos) && findSpots(bcc, pos)) {
                left--;
            }
        }
        if (left == 2 && --ticksUntilRefresh <= 0 && !spots.isEmpty()) {
            ticksUntilRefresh = 4;
            BetterBlockPos oldest = spots.keySet().iterator().next();
            Map<BetterBlockPos, Vec3> before = spots.remove(oldest);
            if (oldest.distSqr(feet) > 64 || !findSpots(bcc, oldest)) {
                spots.put(oldest, before);
            }
        }

        LongOpenHashSet result = new LongOpenHashSet();
        double eyeHeight = ctx.player().getEyeHeight(Pose.CROUCHING);
        spots.forEach((pos, from) -> {
            if (from.isEmpty() || ticksKeptFree.getOrDefault(pos, 0) > MAX_TICKS_KEPT_FREE) {
                return;
            }
            Map.Entry<BetterBlockPos, Vec3> first = from.entrySet().iterator().next();
            BetterBlockPos corner = first.getKey();
            boolean any = false;
            for (BlockPos inTheWay : BlockPos.betweenClosed(Math.min(corner.x, pos.x) - 1, Math.min(corner.y, pos.y) - 1, Math.min(corner.z, pos.z) - 1, Math.max(corner.x, pos.x) + 1, Math.max(corner.y, pos.y) + 2, Math.max(corner.z, pos.z) + 1)) {
                if (inTheWay.equals(pos) || inTheWay.equals(support) || !incorrectPositions.contains(new BetterBlockPos(inTheWay))) {
                    continue;
                }
                if (from.entrySet().stream().allMatch(spot -> isInTheWay(inTheWay, spot.getKey(), eyeHeight, spot.getValue()))) {
                    result.add(inTheWay.asLong());
                    any = true;
                }
            }
            if (any && pos.distSqr(feet) <= 256) {
                ticksKeptFree.merge(pos, 1, Integer::sum);
            }
        });
        keepFree = result;
    }

    /**
     * @return false if it can be placed from anywhere, or not at all at the moment
     */
    private boolean findSpots(BuilderCalculationContext bcc, BetterBlockPos pos) {
        BlockState current = bcc.bsi.get0(pos);
        BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, current);
        if (desired == null || !dependsOnDirection(desired) || !(current.getBlock() instanceof AirBlock) || !hasItemFor(usablePlaceable(), desired)) {
            return false;
        }
        spots.put(pos, desired.canSurvive(ctx.world(), pos) ? calcSpots(bcc, pos, desired, Collections.emptySet(), false) : new HashMap<>());
        return true;
    }

    /**
     * @param pos  what we'd like to put somewhere
     * @param feet where we'd be standing to place something else
     * @param aim  the point that we'd be looking at
     */
    static boolean isInTheWay(BlockPos pos, BlockPos feet, double eyeHeight, Vec3 aim) {
        if (pos.equals(feet) || pos.equals(feet.above())) {
            return true;
        }
        Vec3 eye = new Vec3(feet.getX() + 0.5, feet.getY() + eyeHeight, feet.getZ() + 0.5);
        // slightly smaller, because we're usually aiming at the side of something right next to it
        return new AABB(pos).deflate(0.001).clip(eye, aim).isPresent();
    }

    /**
     * Whether it matters which way we're looking when we place this
     */
    private static boolean dependsOnDirection(BlockState state) {
        return (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) || state.hasProperty(BlockStateProperties.FACING)
                || state.hasProperty(BlockStateProperties.ROTATION_16) || state.hasProperty(BlockStateProperties.ORIENTATION))
                && !Baritone.settings().buildIgnoreDirection.value
                && !Baritone.settings().buildIgnoreProperties.value.contains("facing");
    }

    /**
     * We've been standing in the goal for a while and there's nothing that we can place from here. That's what happens
     * with stairs and the like, they end up facing a direction that depends on where we stand. Being next to them isn't
     * enough, so work out from which positions it does come out right, and go to one of those instead.
     *
     * @return whether any goals changed because of this
     */
    private boolean findPlacesToStand(BuilderCalculationContext bcc) {
        boolean changed = searchPlacesToStand(bcc);
        addSupport(bcc);
        return changed;
    }

    private boolean addSupport(BuilderCalculationContext bcc) {
        for (Map.Entry<BetterBlockPos, Set<BetterBlockPos>> entry : placesToStand.entrySet()) {
            if (entry.getValue().isEmpty() && addSupport(entry.getKey(), bcc)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A log that lies on its side has to be placed against the side of something. If there's nothing next to it, which is
     * what happens with the first one of a beam, then put something there until it's done.
     */
    private boolean addSupport(BetterBlockPos pos, BuilderCalculationContext bcc) {
        if (support != null || supportsTried.getOrDefault(pos, 0) >= 2) {
            return false;
        }
        BlockState current = bcc.bsi.get0(pos);
        BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, current);
        if (desired == null || !desired.hasProperty(BlockStateProperties.AXIS) || !(current.getBlock() instanceof AirBlock) || !hasItemFor(usablePlaceable(), desired)) {
            return false;
        }
        Optional<BlockState> block = Baritone.settings().acceptableThrowawayItems.value.stream()
                .filter(item -> item instanceof BlockItem && ctx.player().getInventory().getNonEquipmentItems().stream().anyMatch(stack -> stack.is(item)))
                .map(item -> ((BlockItem) item).getBlock().defaultBlockState())
                .filter(state -> !state.hasProperty(BlockStateProperties.AXIS) && !(state.getBlock() instanceof FallingBlock))
                .findFirst();
        if (!block.isPresent()) {
            return false;
        }
        for (Direction side : Direction.values()) {
            BetterBlockPos next = pos.relative(side);
            if (side.getAxis() != desired.getValue(BlockStateProperties.AXIS) || !(bcc.bsi.get0(next).getBlock() instanceof AirBlock) || !placementPlausible(next, block.get())) {
                continue;
            }
            for (Direction against : Direction.values()) {
                if (MovementHelper.canPlaceAgainst(ctx, next.relative(against))) {
                    supportsTried.merge(pos, 1, Integer::sum);
                    support = next;
                    supportFor = pos;
                    supportState = block.get();
                    supportTicks = 0;
                    correctBefore.remove(BetterBlockPos.longHash(next));
                    placesToStand.remove(next);
                    triedStandingAt.remove(next);
                    incorrectPositions.add(next);
                    return true;
                }
            }
        }
        return false;
    }

    private void updateSupport(BlockStateInterface bsi) {
        if (support == null) {
            return;
        }
        boolean nowhere = placesToStand.containsKey(support) && placesToStand.get(support).isEmpty();
        if (!nowhere && bsi.get0(supportFor).getBlock() instanceof AirBlock && ++supportTicks < MAX_SUPPORT_TICKS) {
            if (!supported && bsi.get0(support).getBlock() == supportState.getBlock()) {
                supported = true;
                placesToStand.remove(supportFor);
                triedStandingAt.remove(supportFor);
            }
            if (!supported && incorrectPositions != null) {
                incorrectPositions.add(support);
            }
            return;
        }
        // from now on it's a wrong block like any other, or scaffolding if it's not where something belongs
        correctBefore.remove(BetterBlockPos.longHash(support));
        placesToStand.remove(support);
        triedStandingAt.remove(support);
        if (incorrectPositions != null) {
            incorrectPositions.add(support);
        }
        forgetSupport();
    }

    private void forgetSupport() {
        support = null;
        supportFor = null;
        supportState = null;
        supported = false;
    }

    /**
     * Climbing up somewhere can need a block right where something else belongs, and if that something can't be placed
     * then we'd put it there and break it again forever
     *
     * @return whether to give up
     */
    private boolean isGettingNowhere() {
        BetterBlockPos feet = ctx.playerFeet();
        if (incorrectPositions.stream().noneMatch(pos -> pos.distSqr(feet) <= 16 * 16)) {
            return false; // on the way
        }
        if (++ticksWithoutProgress < MAX_TICKS_WITHOUT_PROGRESS) {
            return false;
        }
        ticksWithoutProgress = 0;
        logDirect("Haven't gotten anywhere for a while, " + blocks(incorrectPositions.size()) + " left that I can't get done. Pausing. resume to try again, cancel to cancel");
        logDirect(incorrectPositions.stream()
                .limit(10)
                .map(pos -> String.format("%s %s %s", SettingsUtil.maybeCensor(pos.x), SettingsUtil.maybeCensor(pos.y), SettingsUtil.maybeCensor(pos.z)))
                .collect(Collectors.joining("\n")));
        paused = true;
        return true;
    }

    private boolean searchPlacesToStand(BuilderCalculationContext bcc) {
        BetterBlockPos feet = ctx.playerFeet();
        boolean changed = false;
        int lookedAhead = 0;
        for (BetterBlockPos pos : incorrectPositions) {
            if (pos.distSqr(feet) > 25) {
                continue;
            }
            BlockState current = bcc.bsi.get0(pos);
            BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, current);
            if (desired == null || !(current.getBlock() instanceof AirBlock) || !hasItemFor(usablePlaceable(), desired)) {
                continue;
            }
            Goal goal = placementGoal(pos, bcc);
            if (goal == null) {
                continue;
            }
            boolean there = goal.isInGoal(feet);
            if (!there && !lookAhead) {
                continue;
            }
            if (!there && ++lookedAhead > 32) {
                continue; // that's a lot of raytracing for a single tick, do the rest next time
            }
            VoxelShape shape = desired.getCollisionShape(ctx.world(), pos);
            if (!shape.isEmpty() && !ctx.world().isUnobstructed(ctx.player(), shape.move(pos.getX(), pos.getY(), pos.getZ()))) {
                continue; // something other than us is in the way, it'll probably leave
            }
            boolean survives = desired.canSurvive(ctx.world(), pos);
            if (!there) {
                // we haven't been to this one, but if it can't be placed from anywhere then there's no point in going
                if (!survives || calcPlacesToStand(bcc, pos, desired, Collections.emptySet(), true).isEmpty()) {
                    placesToStand.put(pos, Collections.emptySet());
                    changed = true;
                }
                continue;
            }
            Set<BetterBlockPos> tried = triedStandingAt.computeIfAbsent(pos, p -> new HashSet<>());
            tried.add(feet);
            placesToStand.put(pos, survives ? calcPlacesToStand(bcc, pos, desired, tried, false) : Collections.emptySet());
            changed = true;
        }
        return changed;
    }

    /**
     * @param any stop at the first position that works, no matter how we'd get there
     */
    private Set<BetterBlockPos> calcPlacesToStand(BuilderCalculationContext bcc, BetterBlockPos pos, BlockState desired, Set<BetterBlockPos> tried, boolean any) {
        return calcSpots(bcc, pos, desired, tried, any).keySet();
    }

    private Map<BetterBlockPos, Vec3> calcSpots(BuilderCalculationContext bcc, BetterBlockPos pos, BlockState desired, Set<BetterBlockPos> tried, boolean any) {
        Map<BetterBlockPos, Vec3> onGround = new HashMap<>();
        Map<BetterBlockPos, Vec3> inAir = new HashMap<>();
        double eyeHeight = ctx.player().getEyeHeight(Pose.CROUCHING);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -3; dy <= 2; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BetterBlockPos feet = new BetterBlockPos(pos.x + dx, pos.y + dy, pos.z + dz);
                    if (feet.equals(pos) || feet.above().equals(pos) || tried.contains(feet)) {
                        continue;
                    }
                    if (!MovementHelper.canWalkThrough(bcc, feet.x, feet.y, feet.z) || !MovementHelper.canWalkThrough(bcc, feet.x, feet.y + 1, feet.z)) {
                        continue;
                    }
                    boolean ground = MovementHelper.canWalkOn(bcc, feet.x, feet.y - 1, feet.z);
                    if (!any && !ground && bcc.getSchematic(feet.x, feet.y - 1, feet.z, bcc.bsi.get0(feet.x, feet.y - 1, feet.z)) != null) {
                        continue; // we'd have to put something there that doesn't belong there, break it again, and so on forever
                    }
                    Optional<Placement> placement = possibleToPlace(desired, pos.x, pos.y, pos.z, bcc.bsi, new Vec3(feet.x + 0.5, feet.y + eyeHeight, feet.z + 0.5), true);
                    if (placement.isPresent()) {
                        (ground ? onGround : inAir).put(feet, placement.get().aim);
                        if (any) {
                            return onGround.isEmpty() ? inAir : onGround;
                        }
                    }
                }
            }
        }
        // don't build a pillar just to stand there if we can also do it from the ground
        return onGround.isEmpty() ? inAir : onGround;
    }

    /**
     * What we can place without having to get anything first
     */
    private List<BlockState> usablePlaceable() {
        return Baritone.settings().allowInventory.value ? approxPlaceable : approxPlaceable.subList(0, 9);
    }

    private OptionalInt hasAnyItemThatWouldPlace(BlockState desired, HitResult result, Rotation rot, int slots, boolean sneak) {
        BlockState wanted = TrickyBlocks.placeableVersion(desired);
        Collection<String> ignored = ignoredProperties(Baritone.settings().buildIgnoreDirection.value);
        for (int i = 0; i < slots; i++) {
            ItemStack stack = ctx.player().getInventory().getNonEquipmentItems().get(i);
            if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) {
                continue;
            }
            float originalYaw = ctx.player().getYRot();
            float originalPitch = ctx.player().getXRot();
            // the state depends on the facing of the player sometimes
            ctx.player().setYRot(rot.getYaw());
            ctx.player().setXRot(rot.getPitch());
            BlockPlaceContext meme = new BlockPlaceContext(new UseOnContext(
                    ctx.world(),
                    ctx.player(),
                    InteractionHand.MAIN_HAND,
                    stack,
                    (BlockHitResult) result
            ) {}) { // that {} gives us access to a protected constructor lmfao
                @Override
                public boolean isSecondaryUseActive() {
                    return sneak;
                }
            };
            BlockState wouldBePlaced = stack.getItem() instanceof StandingAndWallBlockItem
                    ? ((IBlockItem) stack.getItem()).baritone$getPlacementState(meme)
                    : ((BlockItem) stack.getItem()).getBlock().getStateForPlacement(meme);
            ctx.player().setYRot(originalYaw);
            ctx.player().setXRot(originalPitch);
            if (wouldBePlaced == null) {
                continue;
            }
            if (!meme.canPlace()) {
                continue;
            }
            if (TrickyBlocks.isGoodStart(wouldBePlaced, wanted, ignored)) {
                return OptionalInt.of(i);
            }
        }
        return OptionalInt.empty();
    }

    private static Vec3[] aabbSideMultipliers(Direction side) {
        switch (side) {
            case UP:
                return new Vec3[]{new Vec3(0.5, 1, 0.5), new Vec3(0.1, 1, 0.5), new Vec3(0.9, 1, 0.5), new Vec3(0.5, 1, 0.1), new Vec3(0.5, 1, 0.9)};
            case DOWN:
                return new Vec3[]{new Vec3(0.5, 0, 0.5), new Vec3(0.1, 0, 0.5), new Vec3(0.9, 0, 0.5), new Vec3(0.5, 0, 0.1), new Vec3(0.5, 0, 0.9)};
            case NORTH:
            case SOUTH:
            case EAST:
            case WEST:
                double x = side.getStepX() == 0 ? 0.5 : (1 + side.getStepX()) / 2D;
                double z = side.getStepZ() == 0 ? 0.5 : (1 + side.getStepZ()) / 2D;
                return new Vec3[]{new Vec3(x, 0.25, z), new Vec3(x, 0.75, z)};
            default: // null
                throw new IllegalStateException("Unexpected side " + side);
        }
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        return onTick(calcFailed, isSafeToCancel, 0);
    }

    private PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel, int recursions) {
        if (recursions > 100) { // onTick calls itself, don't crash
            return new PathingCommand(null, PathingCommandType.SET_GOAL_AND_PATH);
        }
        approxPlaceable = approxPlaceable(36);
        canAddWater = ctx.world().dimension() != Level.NETHER && baritone.getInventoryBehavior().throwaway(false, stack -> stack.is(Items.WATER_BUCKET));
        ticksUntilFix--;
        ticksUntilWaterShows--;
        if (baritone.getInputOverrideHandler().isInputForcedDown(Input.CLICK_LEFT)) {
            ticks = 5;
        } else {
            ticks--;
        }
        baritone.getInputOverrideHandler().clearAllKeys();
        if (paused) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        updateProgress();
        if (scaffolding.isCleaningUp()) {
            PathingCommand command = cleanUp(calcFailed, isSafeToCancel);
            if (command != null) {
                return command;
            }
        }
        if (Baritone.settings().buildInLayers.value) {
            if (realSchematic == null) {
                realSchematic = schematic;
            }
            ISchematic realSchematic = this.realSchematic; // wrap this properly, dont just have the inner class refer to the builderprocess.this
            int minYInclusive;
            int maxYInclusive;
            // layer = 0 should be nothing
            // layer = realSchematic.heightY() should be everything
            if (Baritone.settings().layerOrder.value) { // top to bottom
                maxYInclusive = realSchematic.heightY() - 1;
                minYInclusive = realSchematic.heightY() - layer * Baritone.settings().layerHeight.value;
            } else {
                maxYInclusive = layer * Baritone.settings().layerHeight.value - 1;
                minYInclusive = 0;
            }
            schematic = new ISchematic() {
                @Override
                public BlockState desiredState(int x, int y, int z, BlockState current, List<BlockState> approxPlaceable) {
                    return realSchematic.desiredState(x, y, z, current, BuilderProcess.this.approxPlaceable);
                }

                @Override
                public boolean inSchematic(int x, int y, int z, BlockState currentState) {
                    return ISchematic.super.inSchematic(x, y, z, currentState) && y >= minYInclusive && y <= maxYInclusive && realSchematic.inSchematic(x, y, z, currentState);
                }

                @Override
                public void reset() {
                    realSchematic.reset();
                }

                @Override
                public int widthX() {
                    return realSchematic.widthX();
                }

                @Override
                public int heightY() {
                    return realSchematic.heightY();
                }

                @Override
                public int lengthZ() {
                    return realSchematic.lengthZ();
                }
            };
        }
        updateSupport(new BlockStateInterface(ctx));
        BuilderCalculationContext bcc = new BuilderCalculationContext();
        scaffolding.removeMissing(bcc.bsi);
        if (!recalc(bcc)) {
            if (withoutWater > 0 && ticksUntilWaterShows > 0) {
                // the bucket is empty right away, but the block only changes once the server says so
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            if (Baritone.settings().buildInLayers.value && layer * Baritone.settings().layerHeight.value < stopAtHeight) {
                logDirect("Starting layer " + layer);
                layer++;
                return onTick(calcFailed, isSafeToCancel, recursions + 1);
            }
            // if removing it somehow broke part of the build then don't keep doing that forever
            if (Baritone.settings().buildRemoveScaffolding.value && cleanUps < 2 && scaffolding.start(bcc.bsi)) {
                cleanUps++;
                return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
            }
            Vec3i repeat = Baritone.settings().buildRepeat.value;
            int max = Baritone.settings().buildRepeatCount.value;
            numRepeats++;
            if (repeat.equals(new Vec3i(0, 0, 0)) || (max != -1 && numRepeats >= max)) {
                logDirect(repairing ? "Done repairing" : "Done building");
                if (withoutWater > 0) {
                    logDirect(blocks(withoutWater) + " should have water in them, but I had no water bucket for that. Get some and type repair");
                }
                if (leftDry > 0) {
                    logDirect(blocks(leftDry) + " should have water in them, but would open if I clicked on them with a bucket, so I left them dry");
                }
                if (!cannotFix.isEmpty()) {
                    logDirect(blocks(cannotFix.size()) + " didn't change when I clicked on them");
                }
                if (Baritone.settings().notificationOnBuildFinished.value) {
                    logNotification("Done building", false);
                }
                onLostControl();
                return null;
            }
            // build repeat time
            layer = 0;
            scaffolding.clear();
            cleanUps = 0;
            origin = new BlockPos(origin.getX(), origin.getY(), origin.getZ()).offset(repeat);
            if (!Baritone.settings().buildRepeatSneaky.value) {
                schematic.reset();
            }
            progress = newProgress();
            logDirect("Repeating build in vector " + repeat + ", new origin is " + origin);
            return onTick(calcFailed, isSafeToCancel, recursions + 1);
        }
        if (Baritone.settings().distanceTrim.value) {
            trim();
        }
        updateKeepFree(bcc);
        if (isGettingNowhere()) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }

        Optional<Pair<BetterBlockPos, Rotation>> toBreak = toBreakNearPlayer(bcc);
        if (toBreak.isPresent() && isSafeToCancel && ctx.player().onGround()) {
            // we'd like to pause to break this block
            // only change look direction if it's safe (don't want to fuck up an in progress parkour for example
            Rotation rot = toBreak.get().second();
            BetterBlockPos pos = toBreak.get().first();
            baritone.getLookBehavior().updateTarget(rot, true);
            MovementHelper.switchToBestToolFor(ctx, bcc.get(pos));
            if (ctx.player().isCrouching() || ctx.player().isShiftKeyDown()) {
                // really horrible bug where a block is visible for breaking while sneaking but not otherwise
                // so you can't see it, it goes to place something else, sneaks, then the next tick it tries to break
                // and is unable since it's unsneaked in the intermediary tick
                baritone.getInputOverrideHandler().setInputForceState(Input.SNEAK, true);
            }
            if (ctx.isLookingAt(pos) || ctx.playerRotations().isReallyCloseTo(rot)) {
                baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, true);
            }
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        Optional<Adjustment> toFix = searchForFixable(bcc);
        if (toFix.isPresent() && isSafeToCancel && ctx.player().onGround() && ticks <= 0) {
            fix(toFix.get());
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        List<BlockState> desirableOnHotbar = new ArrayList<>();
        tooClose = false;
        Optional<Placement> toPlace = searchForPlacables(bcc, desirableOnHotbar);
        if (!tooClose) {
            ticksSteppingBack = 0;
        } else if (!toPlace.isPresent() && isSafeToCancel && ctx.player().onGround() && ++ticksSteppingBack <= MAX_TICKS_STEPPING_BACK) {
            stepBack();
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (toPlace.isPresent() && isSafeToCancel && ctx.player().onGround() && ticks <= 0) {
            place(toPlace.get());
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }

        if (Baritone.settings().allowInventory.value) {
            ArrayList<Integer> usefulSlots = new ArrayList<>();
            List<BlockState> noValidHotbarOption = new ArrayList<>();
            outer:
            for (BlockState desired : desirableOnHotbar) {
                for (int i = 0; i < 9; i++) {
                    if (isItemFor(approxPlaceable.get(i), desired)) {
                        usefulSlots.add(i);
                        continue outer;
                    }
                }
                noValidHotbarOption.add(desired);
            }

            // there can be more kinds of blocks around us than slots on the hotbar. if we're stuck with the ones that we
            // have there then go through all of the others
            boolean rotate = stalledTicks > 0 && !toPlace.isPresent() && new HashSet<>(usefulSlots).size() == 9;
            outer:
            for (int k = 0; k < 27; k++) {
                int i = 9 + (rotate ? (nextSlot + k) % 27 : k);
                for (BlockState desired : noValidHotbarOption) {
                    if (isItemFor(approxPlaceable.get(i), desired)) {
                        nextSlot = i - 9 + 1;
                        if (!baritone.getInventoryBehavior().attemptToPutOnHotbar(i, slot -> !rotate && usefulSlots.contains(slot))) {
                            // awaiting inventory move, so pause
                            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
                        }
                        break outer;
                    }
                }
            }
        }

        Goal goal = assemble(bcc, usablePlaceable());
        if (goal != null && !toPlace.isPresent() && !toBreak.isPresent() && isSafeToCancel && ctx.player().onGround() && goal.isInGoal(ctx.playerFeet())) {
            if (++stalledTicks >= 10) {
                stalledTicks = 0;
                if (findPlacesToStand(bcc)) {
                    goal = assemble(bcc, usablePlaceable());
                }
            }
        } else {
            stalledTicks = 0;
        }
        if (goal == null && addSupport(bcc)) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        if (goal == null && lookAhead && placesToStand.values().stream().anyMatch(Set::isEmpty)) {
            // before giving up, go to each of them once instead of only looking from afar. the blocks that we climb up on
            // can be just what was missing to place something against
            lookAhead = false;
            retryImpossible();
            goal = assemble(bcc, usablePlaceable());
        }
        if (goal == null && isSafeToCancel && startRestock(bcc)) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (goal == null && isSafeToCancel && placesToStand.values().stream().anyMatch(Set::isEmpty) && hasNothingToClimbOn() && canGetBlocksToClimbOn(bcc)) {
            return getBlocksToClimbOn(bcc); // they're also what we'd place a beam against
        }
        if (goal == null) {
            goal = assemble(bcc, approxPlaceable, true); // we're far away, so assume that we have our whole inventory to recalculate placeable properly
            if (goal == null) {
                if (Baritone.settings().skipFailedLayers.value && Baritone.settings().buildInLayers.value && layer * Baritone.settings().layerHeight.value < realSchematic.heightY()) {
                    logDirect("Skipping layer that I cannot construct! Layer #" + layer);
                    layer++;
                    return onTick(calcFailed, isSafeToCancel, recursions + 1);
                }
                logDirect("Unable to do it. Pausing. resume to resume, cancel to cancel");
                if (Baritone.settings().buildRemoveScaffolding.value && scaffolding.count() > 0) {
                    logDirect("The scaffolding stays until the build is finished");
                }
                paused = true;
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
        }
        if (isStuckWithoutBlocks()) {
            return getBlocksToClimbOn(bcc);
        }
        return new PathingCommandContext(goal, PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH, bcc);
    }

    /**
     * Without anything to climb or bridge on there might be no way to get to what's left
     */
    private boolean isStuckWithoutBlocks() {
        BetterBlockPos feet = ctx.playerFeet();
        ticksStanding = feet.equals(standingAt) ? ticksStanding + 1 : 0;
        standingAt = feet;
        return ticksStanding >= MAX_TICKS_STANDING && hasNothingToClimbOn();
    }

    private boolean hasNothingToClimbOn() {
        return Baritone.settings().allowPlace.value
                && countInventory().keySet().stream().noneMatch(Baritone.settings().acceptableThrowawayItems.value::contains);
    }

    private Optional<Item> findInChests() {
        ChestProcess chests = baritone.getChestProcess();
        if (!Baritone.settings().buildRestock.value || chests.getChests().all().isEmpty()) {
            return Optional.empty();
        }
        List<Item> candidates = Baritone.settings().acceptableThrowawayItems.value.stream().filter(item -> !notInChests.contains(item)).toList();
        Optional<Item> known = candidates.stream().filter(chests::hasSeen).findFirst();
        return known.isPresent() || chests.hasSeenAll() ? known : candidates.stream().findFirst();
    }

    private boolean canGetBlocksToClimbOn(BuilderCalculationContext bcc) {
        scaffolding.removeMissing(bcc.bsi);
        return findInChests().isPresent() || (reuses < MAX_REUSES && scaffolding.count() > 0);
    }

    private PathingCommand getBlocksToClimbOn(BuilderCalculationContext bcc) {
        ticksStanding = 0;
        supportsTried.clear();
        retryImpossible();
        Optional<Item> inChests = findInChests();
        if (inChests.isPresent()) {
            Item wanted = inChests.get();
            Map<Item, Integer> kept = ChestProcess.keepAtLeast(itemsBefore);
            if (progress.latest() != null) {
                progress.latest().needed().forEach((needed, amount) -> kept.merge(needed, amount, Math::max));
            }
            baritone.getChestProcess().restock(Collections.singletonMap(wanted, 64), kept, this, BuilderCalculationContext::new, moved -> {
                if (!countInventory().containsKey(wanted)) {
                    notInChests.add(wanted);
                }
            });
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        if (reuses < MAX_REUSES && scaffolding.start(bcc.bsi, true)) {
            reuses++;
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        logDirect("Can't get to the rest without blocks to climb on. Pausing. Get some cobblestone or dirt and type resume");
        paused = true;
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    /**
     * There's nothing left that we could do with what we have, so go and get more if there are any marked chests
     */
    private boolean startRestock(BuilderCalculationContext bcc) {
        if (!Baritone.settings().buildRestock.value || progress.latest() == null || baritone.getChestProcess().getChests().all().isEmpty()) {
            return false;
        }
        Map<Item, Integer> have = countInventory();
        Map<Item, Integer> ranOut = new LinkedHashMap<>();
        for (BetterBlockPos pos : incorrectPositions) {
            BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, bcc.bsi.get0(pos));
            int amount = desired == null ? 0 : BuildProgress.itemsFor(desired);
            Item item = amount == 0 ? null : TrickyBlocks.itemFor(desired);
            if (item != null && !have.containsKey(item) && !notInChests.contains(item)) {
                ranOut.merge(item, amount, Integer::sum);
            }
        }
        if (ranOut.isEmpty()) {
            return false;
        }
        Map<Item, Integer> needed = new LinkedHashMap<>(ranOut);
        progress.latest().needed().forEach((item, amount) -> needed.merge(item, amount, Math::max));
        long free = ctx.player().getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
        Map<Item, Integer> kept = ChestProcess.keepAtLeast(itemsBefore);
        needed.forEach((item, amount) -> kept.merge(item, amount, Math::max));
        baritone.getChestProcess().restock(shareSpace(needed, have, (int) free, Item::getDefaultMaxStackSize), kept, this, BuilderCalculationContext::new, moved -> {
            Map<Item, Integer> now = countInventory();
            ranOut.keySet().stream().filter(item -> !now.containsKey(item)).forEach(notInChests::add);
        });
        return true;
    }

    /**
     * If not everything fits then rather take a bit of each than only the first one
     *
     * @return how many of each item we want to have
     */
    static Map<Item, Integer> shareSpace(Map<Item, Integer> needed, Map<Item, Integer> have, int freeSlots, ToIntFunction<Item> stackSize) {
        long kinds = needed.entrySet().stream().filter(e -> have.getOrDefault(e.getKey(), 0) < e.getValue()).count();
        int each = (int) Math.max(1, freeSlots / Math.max(1, kinds));
        Map<Item, Integer> result = new LinkedHashMap<>();
        needed.forEach((item, amount) -> result.put(item, Math.min(amount, have.getOrDefault(item, 0) + each * stackSize.applyAsInt(item))));
        return result;
    }

    private BuildProgress newProgress() {
        ISchematic schematic = realSchematic == null ? this.schematic : realSchematic;
        return new BuildProgress(schematic.widthX(), schematic.heightY(), schematic.lengthZ());
    }

    private void updateProgress() {
        ISchematic schematic = realSchematic == null ? this.schematic : realSchematic;
        BlockStateInterface bsi = new BlockStateInterface(ctx);
        boolean done = progress.tick((x, y, z) -> {
            int blockX = x + origin.getX();
            int blockY = y + origin.getY();
            int blockZ = z + origin.getZ();
            BlockState current = bsi.get0(blockX, blockY, blockZ);
            if (!schematic.inSchematic(x, y, z, current)) {
                return null;
            }
            BlockState desired = schematic.desiredState(x, y, z, current, approxPlaceable);
            if (desired == null) {
                return null;
            }
            boolean correct = bsi.worldContainsLoadedChunk(blockX, blockZ)
                    ? isCorrect(blockX, blockY, blockZ, current, desired)
                    : observedCompleted.contains(BetterBlockPos.longHash(blockX, blockY, blockZ));
            return new BuildProgress.Position(desired, correct);
        });
        if (done && !checkedMaterials) {
            checkedMaterials = true;
            if (Baritone.settings().buildMaterialsCheck.value && !ctx.player().isCreative()) {
                checkMaterials();
            }
        }
    }

    private void checkMaterials() {
        BuildProgress.Count count = progress.latest();
        Map<Item, Integer> missing = count.missing(countInventory());
        if (!missing.isEmpty()) {
            String list = missing.entrySet().stream()
                    .limit(10)
                    .map(e -> e.getValue() + "x " + e.getKey().getName(new ItemStack(e.getKey())).getString())
                    .collect(Collectors.joining(", "));
            logDirect("You don't have everything for this build. Missing: " + list + (missing.size() > 10 ? " and " + (missing.size() - 10) + " more kinds of blocks" : "")
                    + (Baritone.settings().buildRestock.value && !baritone.getChestProcess().getChests().all().isEmpty() ? ". Going to look in the marked chests once it runs out" : ""));
        }
        if (count.remaining() > 0 && ctx.player().getInventory().getNonEquipmentItems().stream().noneMatch(stack -> stack.is(ItemTags.PICKAXES))) {
            logDirect("You don't have a pickaxe, so digging and removing scaffolding will be slow");
        }
    }

    /**
     * @return how many of each item we're carrying
     */
    public Map<Item, Integer> countInventory() {
        Map<Item, Integer> have = new HashMap<>();
        for (ItemStack stack : ctx.player().getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty()) {
                have.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        return have;
    }

    /**
     * @return how far the build is, null if there's none
     */
    public BuildProgress getProgress() {
        return progress;
    }

    private PathingCommand cleanUp(boolean calcFailed, boolean isSafeToCancel) {
        // these don't change while we're cleaning up, but the pathing thread might still be going when they're gone
        ISchematic schematic = realSchematic == null ? this.schematic : realSchematic;
        Vec3i origin = this.origin;
        return scaffolding.onTick(calcFailed, isSafeToCancel, ticks == 5, pos -> partOfBuild(schematic, origin, pos));
    }

    /**
     * @return whether we can place this from here. It'll take a few ticks, so keep calling this until it's there
     */
    boolean placeFromHere(BlockState state, BlockPos pos, BlockStateInterface bsi) {
        Optional<Placement> placement = possibleToPlace(state, pos.getX(), pos.getY(), pos.getZ(), bsi);
        placement.ifPresent(this::place);
        return placement.isPresent();
    }

    private void place(Placement placement) {
        baritone.getLookBehavior().updateTarget(placement.rot, true);
        ctx.player().getInventory().setSelectedSlot(placement.hotbarSelection);
        baritone.getInputOverrideHandler().setInputForceState(Input.SNEAK, placement.sneak);
        if (ctx.player().isShiftKeyDown() != placement.sneak) {
            return; // takes a tick, and without it we'd open a furnace or chest instead of placing something against it
        }
        if ((ctx.isLookingAt(placement.placeAgainst) && ((BlockHitResult) ctx.objectMouseOver()).getDirection().equals(placement.side)) || ctx.playerRotations().isReallyCloseTo(placement.rot)) {
            baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
        }
    }

    private boolean recalc(BuilderCalculationContext bcc) {
        if (incorrectPositions == null) {
            incorrectPositions = new HashSet<>();
            fullRecalc(bcc);
            if (incorrectPositions.isEmpty()) {
                return false;
            }
        }
        recalcNearby(bcc);
        if (incorrectPositions.isEmpty()) {
            fullRecalc(bcc);
        }
        return !incorrectPositions.isEmpty();
    }

    private void trim() {
        HashSet<BetterBlockPos> copy = new HashSet<>(incorrectPositions);
        copy.removeIf(pos -> pos.distSqr(ctx.player().blockPosition()) > 200);
        if (!copy.isEmpty()) {
            incorrectPositions = copy;
        }
    }

    private void recalcNearby(BuilderCalculationContext bcc) {
        BetterBlockPos center = ctx.playerFeet();
        int radius = Baritone.settings().builderTickScanRadius.value;
        boolean progress = false;
        boolean onlySupport = true;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = center.x + dx;
                    int y = center.y + dy;
                    int z = center.z + dz;
                    BlockState desired = bcc.getSchematic(x, y, z, bcc.bsi.get0(x, y, z));
                    if (desired != null) {
                        // we care about this position
                        BetterBlockPos pos = new BetterBlockPos(x, y, z);
                        if (isCorrect(x, y, z, bcc.bsi.get0(x, y, z), desired)) {
                            boolean firstTime = correctBefore.add(BetterBlockPos.longHash(pos));
                            if (incorrectPositions.remove(pos) && firstTime) {
                                progress = true;
                                onlySupport &= pos.equals(support);
                            }
                            observedCompleted.add(BetterBlockPos.longHash(pos));
                        } else {
                            incorrectPositions.add(pos);
                            observedCompleted.remove(BetterBlockPos.longHash(pos));
                        }
                    }
                }
            }
        }
        if (progress) {
            ticksWithoutProgress = 0;
            if (!onlySupport) {
                reuses = 0;
                supportsTried.clear();
            }
            // a new block is something new to place against, so what was impossible before might work now
            // only count each position once though, otherwise a block that keeps getting placed and broken again (like
            // what we climb up on) means that we never find out that the rest is impossible
            lookAhead = true;
            retryImpossible();
        }
    }

    private void retryImpossible() {
        placesToStand.values().removeIf(Set::isEmpty);
        triedStandingAt.keySet().retainAll(placesToStand.keySet());
    }

    private void fullRecalc(BuilderCalculationContext bcc) {
        incorrectPositions = new HashSet<>();
        withoutWater = 0;
        leftDry = 0;
        for (int y = 0; y < schematic.heightY(); y++) {
            for (int z = 0; z < schematic.lengthZ(); z++) {
                for (int x = 0; x < schematic.widthX(); x++) {
                    int blockX = x + origin.getX();
                    int blockY = y + origin.getY();
                    int blockZ = z + origin.getZ();
                    BlockState current = bcc.bsi.get0(blockX, blockY, blockZ);
                    if (!schematic.inSchematic(x, y, z, current)) {
                        continue;
                    }
                    if (bcc.bsi.worldContainsLoadedChunk(blockX, blockZ)) { // check if its in render distance, not if its in cache
                        // we can directly observe this block, it is in render distance
                        BlockState desired = schematic.desiredState(x, y, z, current, this.approxPlaceable);
                        if (isCorrect(blockX, blockY, blockZ, current, desired)) {
                            if (isDry(current, desired) && !cannotFix.contains(BlockPos.asLong(blockX, blockY, blockZ))) {
                                if (canBeFilled(desired)) {
                                    withoutWater++;
                                } else {
                                    leftDry++;
                                }
                            }
                            observedCompleted.add(BetterBlockPos.longHash(blockX, blockY, blockZ));
                        } else {
                            incorrectPositions.add(new BetterBlockPos(blockX, blockY, blockZ));
                            observedCompleted.remove(BetterBlockPos.longHash(blockX, blockY, blockZ));
                            if (incorrectPositions.size() > Baritone.settings().incorrectSize.value) {
                                return;
                            }
                        }
                        continue;
                    }
                    // this is not in render distance
                    if (!observedCompleted.contains(BetterBlockPos.longHash(blockX, blockY, blockZ))) {
                        // and we've never seen this position be correct
                        // therefore mark as incorrect
                        incorrectPositions.add(new BetterBlockPos(blockX, blockY, blockZ));
                        if (incorrectPositions.size() > Baritone.settings().incorrectSize.value) {
                            return;
                        }
                    }
                }
            }
        }
    }

    private Goal assemble(BuilderCalculationContext bcc, List<BlockState> approxPlaceable) {
        return assemble(bcc, approxPlaceable, false);
    }

    private Goal assemble(BuilderCalculationContext bcc, List<BlockState> approxPlaceable, boolean logMissing) {
        if (support != null) {
            // it's only there for a moment, so don't go anywhere else and use up what we need for it
            BetterBlockPos next = supported ? supportFor : support;
            Goal goal = bcc.bsi.get0(next).getBlock() instanceof AirBlock ? placementGoal(next, bcc) : null;
            if (goal != null) {
                return goal;
            }
        }
        List<BetterBlockPos> placeable = new ArrayList<>();
        List<BetterBlockPos> breakable = new ArrayList<>();
        List<Goal> fixable = new ArrayList<>();
        List<BetterBlockPos> sourceLiquids = new ArrayList<>();
        List<BetterBlockPos> flowingLiquids = new ArrayList<>();
        Map<BlockState, Integer> missing = new HashMap<>();
        List<BetterBlockPos> outOfBounds = new ArrayList<>();
        List<BetterBlockPos> nowhereToStand = new ArrayList<>();
        incorrectPositions.forEach(pos -> {
            BlockState state = bcc.bsi.get0(pos);
            if (state.getBlock() instanceof AirBlock) {
                BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, state);
                if (desired == null) {
                    outOfBounds.add(pos);
                } else if (hasItemFor(approxPlaceable, desired)) {
                    placeable.add(pos);
                } else {
                    missing.put(desired, 1 + missing.getOrDefault(desired, 0));
                }
            } else {
                if (state.getBlock() instanceof LiquidBlock) {
                    // if the block itself is JUST a liquid (i.e. not just a waterlogged block), we CANNOT break it
                    // TODO for 1.13 make sure that this only matches pure water, not waterlogged blocks
                    if (!MovementHelper.possiblyFlowing(state)) {
                        // if it's a source block then we want to replace it with a throwaway
                        sourceLiquids.add(pos);
                    } else {
                        flowingLiquids.add(pos);
                    }
                } else {
                    BlockState desired = bcc.getSchematic(pos.x, pos.y, pos.z, state);
                    TrickyBlocks.Fix fix = desired == null ? null : fixFor(state, desired);
                    if (fix == null) {
                        breakable.add(pos);
                    } else if (fix == TrickyBlocks.Fix.ADD && !hasItemFor(approxPlaceable, desired)) {
                        missing.put(desired, 1 + missing.getOrDefault(desired, 0));
                    } else {
                        fixable.add(fix == TrickyBlocks.Fix.ADD ? new GoalAddTo(pos) : new GoalBreak(pos));
                    }
                }
            }
        });
        incorrectPositions.removeAll(outOfBounds);
        List<Goal> toBreak = new ArrayList<>();
        breakable.forEach(pos -> toBreak.add(breakGoal(pos, bcc)));
        List<Goal> toPlace = new ArrayList<>(fixable);
        // List.contains for every position was quadratic, and placeable is in the thousands on a big build
        Set<BetterBlockPos> placeableSet = new HashSet<>(placeable);
        // what's above something impossible doesn't have to wait for it
        placesToStand.forEach((pos, stand) -> {
            if (stand.isEmpty()) {
                placeableSet.remove(pos);
            }
        });
        List<Goal> later = new ArrayList<>();
        placeable.forEach(pos -> {
            if (!placeableSet.contains(pos.below()) && !placeableSet.contains(pos.below(2))) {
                Goal goal = placementGoal(pos, bcc);
                if (goal != null && keepFree.contains(BlockPos.asLong(pos.x, pos.y, pos.z))) {
                    later.add(goal);
                    return;
                }
                if (goal instanceof GoalPlace && dependsOnDirection(bcc.getSchematic(pos.x, pos.y, pos.z, bcc.bsi.get0(pos)))) {
                    later.add(goal); // there's nothing to place it against yet
                    return;
                }
                if (goal == null) {
                    nowhereToStand.add(pos);
                } else {
                    toPlace.add(goal);
                }
            }
        });
        sourceLiquids.forEach(pos -> toPlace.add(new GoalBlock(pos.above())));
        if (toPlace.isEmpty() && toBreak.isEmpty() && !later.isEmpty()) {
            // whatever we've been waiting for isn't going to happen
            spots.keySet().forEach(pos -> ticksKeptFree.put(pos, MAX_TICKS_KEPT_FREE + 1));
            keepFree = new LongOpenHashSet();
            toPlace.addAll(later);
        }

        if (!toPlace.isEmpty()) {
            return new JankyGoalComposite(new GoalComposite(toPlace.toArray(new Goal[0])), new GoalComposite(toBreak.toArray(new Goal[0])));
        }
        if (toBreak.isEmpty()) {
            if (logMissing && !missing.isEmpty()) {
                logDirect("Missing materials for at least:");
                logDirect(missing.entrySet().stream()
                        .map(e -> String.format("%sx %s", e.getValue(), e.getKey()))
                        .collect(Collectors.joining("\n")));
            }
            if (logMissing && !nowhereToStand.isEmpty()) {
                logDirect("Found no way to place these the right way around:");
                logDirect(nowhereToStand.stream()
                        .map(p -> String.format("%s %s %s %s", p.x, p.y, p.z, bcc.getSchematic(p.x, p.y, p.z, bcc.bsi.get0(p))))
                        .collect(Collectors.joining("\n")));
            }
            if (logMissing && !flowingLiquids.isEmpty()) {
                logDirect("Unreplaceable liquids at at least:");
                logDirect(flowingLiquids.stream()
                        .map(p -> String.format("%s %s %s", p.x, p.y, p.z))
                        .collect(Collectors.joining("\n")));
            }
            return null;
        }
        return new GoalComposite(toBreak.toArray(new Goal[0]));
    }

    public static class JankyGoalComposite implements Goal {

        private final Goal primary;
        private final Goal fallback;

        public JankyGoalComposite(Goal primary, Goal fallback) {
            this.primary = primary;
            this.fallback = fallback;
        }


        @Override
        public boolean isInGoal(int x, int y, int z) {
            return primary.isInGoal(x, y, z) || fallback.isInGoal(x, y, z);
        }

        @Override
        public double heuristic(int x, int y, int z) {
            return primary.heuristic(x, y, z);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || getClass() != o.getClass()) {
                return false;
            }

            JankyGoalComposite goal = (JankyGoalComposite) o;
            return Objects.equals(primary, goal.primary)
                    && Objects.equals(fallback, goal.fallback);
        }

        @Override
        public int hashCode() {
            int hash = -1701079641;
            hash = hash * 1196141026 + primary.hashCode();
            hash = hash * -80327868 + fallback.hashCode();
            return hash;
        }

        @Override
        public String toString() {
            return "JankyComposite Primary: " + primary + " Fallback: " + fallback;
        }
    }

    public static class GoalBreak extends GoalGetToBlock {

        public GoalBreak(BlockPos pos) {
            super(pos);
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            // can't stand right on top of a block, that might not work (what if it's unsupported, can't break then)
            if (y > this.y) {
                return false;
            }
            // but any other adjacent works for breaking, including inside or below
            return super.isInGoal(x, y, z);
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalBreak{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 1636324008;
        }
    }

    /**
     * Next to something that needs more on top
     */
    public static class GoalAddTo extends GoalGetToBlock {

        public GoalAddTo(BlockPos pos) {
            super(pos);
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            return Math.max(Math.abs(x - this.x), Math.abs(z - this.z)) == 1 && (y == this.y || y == this.y + 1);
        }

        @Override
        public double heuristic(int x, int y, int z) {
            // prioritize lower y coordinates, like the other goals for placing
            return this.y * 100 + super.heuristic(x, y, z);
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalAddTo{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 1244360273;
        }
    }

    /**
     * @return where to go to place this block, or null if there's nowhere to place it from at the moment
     */
    private Goal placementGoal(BlockPos pos, BuilderCalculationContext bcc) {
        Set<BetterBlockPos> stand = placesToStand.get(new BetterBlockPos(pos));
        if (stand != null) {
            return stand.isEmpty() ? null : new GoalComposite(stand.stream().map(feet -> new GoalPlaceFrom(feet, pos)).toArray(Goal[]::new));
        }
        if (!(ctx.world().getBlockState(pos).getBlock() instanceof AirBlock)) {  // TODO can this even happen?
            return new GoalPlace(pos);
        }
        boolean allowSameLevel = !(ctx.world().getBlockState(pos.above()).getBlock() instanceof AirBlock);
        BlockState current = ctx.world().getBlockState(pos);
        BlockState desired = bcc.getSchematic(pos.getX(), pos.getY(), pos.getZ(), current);
        boolean allowOnTop = desired == null || !dependsOnDirection(desired);
        Set<BetterBlockPos> known = spots.getOrDefault(new BetterBlockPos(pos), Collections.emptyMap()).keySet();
        if (!known.isEmpty() && known.stream().allMatch(feet -> MovementHelper.canWalkOn(bcc, feet.x, feet.y - 1, feet.z))) {
            return new GoalComposite(known.stream().map(feet -> new GoalPlaceFrom(feet, pos)).toArray(Goal[]::new));
        }
        for (Direction facing : Movement.HORIZONTALS_BUT_ALSO_DOWN_____SO_EVERY_DIRECTION_EXCEPT_UP) {
            //noinspection ConstantConditions
            if (MovementHelper.canPlaceAgainst(ctx, pos.relative(facing)) && placementPlausible(pos, desired)) {
                return new GoalAdjacent(pos, pos.relative(facing), allowSameLevel, allowOnTop);
            }
        }
        return new GoalPlace(pos);
    }

    private Goal breakGoal(BlockPos pos, BuilderCalculationContext bcc) {
        if (Baritone.settings().goalBreakFromAbove.value && bcc.bsi.get0(pos.above()).getBlock() instanceof AirBlock && bcc.bsi.get0(pos.above(2)).getBlock() instanceof AirBlock) { // TODO maybe possible without the up(2) check?
            return new JankyGoalComposite(new GoalBreak(pos), new GoalGetToBlock(pos.above()) {
                @Override
                public boolean isInGoal(int x, int y, int z) {
                    if (y > this.y || (x == this.x && y == this.y && z == this.z)) {
                        return false;
                    }
                    return super.isInGoal(x, y, z);
                }
            });
        }
        return new GoalBreak(pos);
    }

    public static class GoalAdjacent extends GoalGetToBlock {

        private boolean allowSameLevel;
        private boolean allowOnTop;
        private BlockPos no;

        public GoalAdjacent(BlockPos pos, BlockPos no, boolean allowSameLevel) {
            this(pos, no, allowSameLevel, true);
        }

        /**
         * @param allowOnTop whether we can stand on it, which means that it (or something else) gets placed on the way there
         */
        public GoalAdjacent(BlockPos pos, BlockPos no, boolean allowSameLevel, boolean allowOnTop) {
            super(pos);
            this.no = no;
            this.allowSameLevel = allowSameLevel;
            this.allowOnTop = allowOnTop;
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            if (x == this.x && y == this.y && z == this.z) {
                return false;
            }
            if (x == no.getX() && y == no.getY() && z == no.getZ()) {
                return false;
            }
            if (!allowSameLevel && y == this.y - 1) {
                return false;
            }
            if (!allowOnTop && x == this.x && z == this.z && y > this.y) {
                return false;
            }
            if (y < this.y - 1) {
                return false;
            }
            return super.isInGoal(x, y, z);
        }

        @Override
        public double heuristic(int x, int y, int z) {
            // prioritize lower y coordinates
            return this.y * 100 + super.heuristic(x, y, z);
        }

        @Override
        public boolean equals(Object o) {
            if (!super.equals(o)) {
                return false;
            }

            GoalAdjacent goal = (GoalAdjacent) o;
            return allowSameLevel == goal.allowSameLevel
                    && allowOnTop == goal.allowOnTop
                    && Objects.equals(no, goal.no);
        }

        @Override
        public int hashCode() {
            int hash = 806368046;
            hash = hash * 1412661222 + super.hashCode();
            hash = hash * 1730799370 + (int) BetterBlockPos.longHash(no.getX(), no.getY(), no.getZ());
            hash = hash * 260592149 + (allowSameLevel ? -1314802005 : 1565710265);
            hash = hash * 31 + (allowOnTop ? 1 : 0);
            return hash;
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalAdjacent{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }
    }

    public static class GoalPlace extends GoalBlock {

        public GoalPlace(BlockPos placeAt) {
            super(placeAt.above());
        }

        @Override
        public double heuristic(int x, int y, int z) {
            // prioritize lower y coordinates
            return this.y * 100 + super.heuristic(x, y, z);
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 1910811835;
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalPlace{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }
    }

    public static class GoalPlaceFrom extends GoalBlock {

        private final int placeY;

        public GoalPlaceFrom(BlockPos feet, BlockPos placeAt) {
            super(feet);
            this.placeY = placeAt.getY();
        }

        @Override
        public double heuristic(int x, int y, int z) {
            // prioritize lower y coordinates, on the same scale as the other goals for placing
            return this.placeY * 100 + super.heuristic(x, y, z);
        }

        @Override
        public boolean equals(Object o) {
            return super.equals(o) && placeY == ((GoalPlaceFrom) o).placeY;
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 1910811835 + placeY;
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalPlaceFrom{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }
    }

    @Override
    public void onLostControl() {
        forgetPlacesToStand();
        scaffolding.clear();
        cleanUps = 0;
        incorrectPositions = null;
        name = null;
        schematic = null;
        realSchematic = null;
        layer = Baritone.settings().startAtLayer.value;
        numRepeats = 0;
        paused = false;
        observedCompleted = null;
        progress = null;
        repairing = false;
        forgetFixes();
    }

    @Override
    public String displayName0() {
        return paused ? "Builder Paused" : (scaffolding.isCleaningUp() ? "Removing scaffolding of " : repairing ? "Repairing " : "Building ") + name;
    }

    @Override
    public Optional<Integer> getMinLayer() {
        if (Baritone.settings().buildInLayers.value) {
            return Optional.of(this.layer);
        }
        return Optional.empty();
    }

    @Override
    public Optional<Integer> getMaxLayer() {
        if (Baritone.settings().buildInLayers.value) {
            return Optional.of(this.stopAtHeight);
        }
        return Optional.empty();
    }

    private List<BlockState> approxPlaceable(int size) {
        List<BlockState> result = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            ItemStack stack = ctx.player().getInventory().getNonEquipmentItems().get(i);
            if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) {
                result.add(Blocks.AIR.defaultBlockState());
                continue;
            }
            // <toxic cloud>
            BlockState itemState = ((BlockItem) stack.getItem())
                .getBlock()
                .getStateForPlacement(
                    new BlockPlaceContext(
                        new UseOnContext(ctx.world(), ctx.player(), InteractionHand.MAIN_HAND, stack, new BlockHitResult(new Vec3(ctx.player().position().x, ctx.player().position().y, ctx.player().position().z), Direction.UP, ctx.playerFeet(), false)) {}
                    )
                );
            if (itemState != null) {
                result.add(itemState);
            } else {
                result.add(((BlockItem) stack.getItem()).getBlock().defaultBlockState()); // a ladder can't be here, but we do have one
            }
            // </toxic cloud>
        }
        return result;
    }

    private static Collection<String> ignoredProperties(boolean ignoreDirection) {
        List<String> ignored = Baritone.settings().buildIgnoreProperties.value;
        if (!ignoreDirection) {
            return ignored;
        }
        Set<String> all = new HashSet<>(ignored);
        ORIENTATION_PROPS.forEach(property -> all.add(property.getName()));
        return all;
    }

    private boolean sameBlockstate(BlockState current, BlockState desired) {
        if (current.getBlock() != desired.getBlock()) {
            return false;
        }
        Collection<String> ignored = ignoredProperties(Baritone.settings().buildIgnoreDirection.value);
        for (Property<?> prop : desired.getProperties()) {
            if (prop == BlockStateProperties.WATERLOGGED && !(canAddWater && isWaterlogged(desired) && canBeFilled(desired))) {
                continue; // water that's too much doesn't hurt, and what's missing gets mentioned in the end
            }
            if (TrickyBlocks.differs(current, desired, prop) && !ignored.contains(prop.getName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * With a normal click it'd open, and while sneaking the water ends up next to it
     */
    private static boolean canBeFilled(BlockState state) {
        return !TrickyBlocks.reactsToClicks(state);
    }

    private static boolean isDry(BlockState current, BlockState desired) {
        return current.getBlock() == desired.getBlock() && isWaterlogged(desired) && !isWaterlogged(current);
    }

    private static String blocks(int amount) {
        return amount + (amount == 1 ? " block" : " blocks");
    }

    private static boolean isWaterlogged(BlockState state) {
        return state.getOptionalValue(BlockStateProperties.WATERLOGGED).orElse(false);
    }

    /**
     * Whether an item can become the desired block. The state we know for an item is how it'd come out if it was placed
     * looking the way we're looking right now, so the direction says nothing about whether we have the right item.
     */
    private static boolean isItemFor(BlockState item, BlockState desired) {
        return !(item.getBlock() instanceof AirBlock) && item.getBlock().asItem() == TrickyBlocks.itemFor(desired);
    }

    private static boolean hasItemFor(Collection<BlockState> items, BlockState desired) {
        return items.stream().anyMatch(item -> isItemFor(item, desired));
    }

    /**
     * @return what it takes to get from one to the other without breaking it, or null
     */
    private TrickyBlocks.Fix fixFor(BlockState current, BlockState desired) {
        if (current.getBlock() != desired.getBlock()) {
            return null;
        }
        return TrickyBlocks.fix(current, desired, ignoredProperties(Baritone.settings().buildIgnoreDirection.value), canAddWater && canBeFilled(desired));
    }

    private boolean isCorrect(int x, int y, int z, BlockState current, BlockState desired) {
        return valid(current, desired) || cannotFix.contains(BlockPos.asLong(x, y, z));
    }

    private boolean valid(BlockState current, BlockState desired) {
        if (desired == null) {
            return true;
        }
        if (current.getBlock() instanceof LiquidBlock && Baritone.settings().okIfWater.value) {
            return true;
        }
        if (desired.getBlock() instanceof AirBlock) {
            return repairing || current.getBlock() instanceof AirBlock || Baritone.settings().buildIgnoreBlocks.value.contains(current.getBlock());
        }
        if (current.getBlock() instanceof AirBlock && Baritone.settings().okIfAir.value.contains(desired.getBlock())) {
            return true;
        }
        if (!(current.getBlock() instanceof AirBlock) && Baritone.settings().buildIgnoreExisting.value) {
            return true;
        }
        if (Baritone.settings().buildValidSubstitutes.value.getOrDefault(desired.getBlock(), Collections.emptyList()).contains(current.getBlock())) {
            return true;
        }
        if (current.equals(desired)) {
            return true;
        }
        if (TrickyBlocks.comesWithOtherBlock(desired)) {
            return current.getBlock() instanceof AirBlock || current.getBlock() == desired.getBlock();
        }
        return sameBlockstate(TrickyBlocks.placeableVersion(current), TrickyBlocks.placeableVersion(desired));
    }

    private record Adjustment(BetterBlockPos pos, Rotation rot, TrickyBlocks.Fix fix, BlockState desired, boolean fromAbove) {}

    private Optional<Adjustment> searchForFixable(BuilderCalculationContext bcc) {
        BetterBlockPos center = ctx.playerFeet();
        double reach = ctx.playerController().getBlockReachDistance();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -5; dy <= 5; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    BetterBlockPos pos = new BetterBlockPos(center.x + dx, center.y + dy, center.z + dz);
                    BlockState curr = bcc.bsi.get0(pos);
                    BlockState desired = curr.getBlock() instanceof AirBlock ? null : bcc.getSchematic(pos.x, pos.y, pos.z, curr);
                    if (desired == null || isCorrect(pos.x, pos.y, pos.z, curr, desired)) {
                        continue;
                    }
                    TrickyBlocks.Fix fix = fixFor(curr, desired);
                    if (fix == null) {
                        continue;
                    }
                    if (fix == TrickyBlocks.Fix.ADD && (!hasItemFor(usablePlaceable(), desired) || !placementPlausible(pos, desired))) {
                        continue;
                    }
                    boolean fromAbove = fix == TrickyBlocks.Fix.ADD && (desired.hasProperty(BlockStateProperties.SLAB_TYPE) || desired.hasProperty(BlockStateProperties.LAYERS));
                    Optional<Rotation> rot;
                    if (fromAbove) {
                        VoxelShape shape = curr.getShape(ctx.world(), pos);
                        double top = shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
                        rot = RotationUtils.reachableOffset(ctx, pos, new Vec3(pos.x + 0.5, pos.y + top, pos.z + 0.5), reach, false);
                        if (rot.isPresent()) {
                            HitResult hit = RayTraceUtils.rayTraceTowards(ctx.player(), rot.get(), reach);
                            if (!(hit instanceof BlockHitResult) || ((BlockHitResult) hit).getDirection() != Direction.UP) {
                                continue;
                            }
                        }
                    } else {
                        rot = RotationUtils.reachable(ctx, pos, reach);
                    }
                    if (rot.isPresent()) {
                        return Optional.of(new Adjustment(pos, rot.get(), fix, desired, fromAbove));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private void fix(Adjustment adjustment) {
        baritone.getLookBehavior().updateTarget(adjustment.rot(), true);
        // the water would end up next to the block
        baritone.getInputOverrideHandler().setInputForceState(Input.SNEAK, false);
        Item item = switch (adjustment.fix()) {
            case ADD -> TrickyBlocks.itemFor(adjustment.desired());
            case WATER -> Items.WATER_BUCKET;
            case CLICK -> null;
        };
        if (item != null) {
            baritone.getInventoryBehavior().throwaway(true, stack -> stack.is(item));
            if (!ctx.player().getMainHandItem().is(item)) {
                return; // it's on its way
            }
        }
        if (ticksUntilFix > 0 || ctx.player().isShiftKeyDown() || !ctx.isLookingAt(adjustment.pos())) {
            return;
        }
        if (adjustment.fromAbove() && ((BlockHitResult) ctx.objectMouseOver()).getDirection() != Direction.UP) {
            return;
        }
        // a note block can take 24 clicks, and when the server is slow we might go too far and have to go around again
        if (fixAttempts.merge(adjustment.pos(), 1, Integer::sum) > 60) {
            LongOpenHashSet copy = new LongOpenHashSet(cannotFix);
            copy.add(adjustment.pos().asLong());
            cannotFix = copy;
            return;
        }
        ticksUntilFix = 8;
        if (adjustment.fix() == TrickyBlocks.Fix.WATER) {
            ticksUntilWaterShows = TICKS_UNTIL_WATER_SHOWS;
        }
        baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
    }
    public class BuilderCalculationContext extends CalculationContext {

        private final List<BlockState> placeable;
        private final ISchematic schematic;
        private final int originX;
        private final int originY;
        private final int originZ;
        private final LongOpenHashSet keepFree;
        private final BetterBlockPos support;
        private final BlockState supportState;

        public BuilderCalculationContext() {
            super(BuilderProcess.this.baritone, true); // wew lad
            this.placeable = approxPlaceable(9);
            this.schematic = BuilderProcess.this.schematic;
            this.originX = origin.getX();
            this.originY = origin.getY();
            this.originZ = origin.getZ();
            this.keepFree = BuilderProcess.this.keepFree;
            this.support = BuilderProcess.this.support;
            this.supportState = BuilderProcess.this.supportState;

            this.jumpPenalty += 10;
            this.backtrackCostFavoringCoefficient = 1;
        }

        private BlockState getSchematic(int x, int y, int z, BlockState current) {
            if (support != null && x == support.x && y == support.y && z == support.z) {
                return supportState;
            }
            if (schematic.inSchematic(x - originX, y - originY, z - originZ, current)) {
                return schematic.desiredState(x - originX, y - originY, z - originZ, current, BuilderProcess.this.approxPlaceable);
            } else {
                return null;
            }
        }

        @Override
        public double costOfPlacingAt(int x, int y, int z, BlockState current) {
            if (isPossiblyProtected(x, y, z) || !worldBorder.canPlaceAt(x, z)) { // make calculation fail properly if we can't build
                return COST_INF;
            }
            if (keepFree.contains(BlockPos.asLong(x, y, z))) {
                return COST_INF;
            }
            BlockState sch = getSchematic(x, y, z, current);
            if (sch != null) {
                // TODO this can return true even when allowPlace is off.... is that an issue?
                if (sch.getBlock() instanceof AirBlock) {
                    // we want this to be air, but they're asking if they can place here
                    // this won't be a schematic block, this will be a throwaway
                    return placeBlockCost * Baritone.settings().placeIncorrectBlockPenaltyMultiplier.value; // we're going to have to break it eventually
                }
                // by the time we get there we might be looking somewhere else
                if (placeable.contains(sch) && !dependsOnDirection(sch)) {
                    return 0; // thats right we gonna make it FREE to place a block where it should go in a structure
                    // no place block penalty at all 😎
                    // i'm such an idiot that i just tried to copy and paste the epic gamer moment emoji too
                    // get added to unicode when?
                }
                if (!hasThrowaway) {
                    return COST_INF;
                }
                // we want it to be something that we don't have
                // even more of a pain to place something wrong
                return placeBlockCost * 1.5 * Baritone.settings().placeIncorrectBlockPenaltyMultiplier.value;
            } else {
                if (hasThrowaway) {
                    return placeBlockCost;
                } else {
                    return COST_INF;
                }
            }
        }

        @Override
        public double breakCostMultiplierAt(int x, int y, int z, BlockState current) {
            if ((!allowBreak && !allowBreakAnyway.contains(current.getBlock())) || isPossiblyProtected(x, y, z)) {
                return COST_INF;
            }
            BlockState sch = getSchematic(x, y, z, current);
            if (sch != null) {
                if (sch.getBlock() instanceof AirBlock) {
                    // it should be air
                    // regardless of current contents, we can break it, unless it was added on purpose
                    return repairing ? Baritone.settings().breakCorrectBlockPenaltyMultiplier.value : 1;
                }
                // it should be a real block
                // is it already that block?
                BlockState there = bsi.get0(x, y, z);
                if (isCorrect(x, y, z, there, sch) || fixFor(there, sch) != null) {
                    return Baritone.settings().breakCorrectBlockPenaltyMultiplier.value;
                } else {
                    // can break if it's wrong
                    // would be great to return less than 1 here, but that would actually make the cost calculation messed up
                    // since we're breaking a block, if we underestimate the cost, then it'll fail when it really takes the correct amount of time
                    return 1;

                }
                // TODO do blocks in render distace only?
                // TODO allow breaking blocks that we have a tool to harvest and immediately place back?
            } else {
                return 1; // why not lol
            }
        }
    }
}
