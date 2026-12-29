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

import com.google.common.collect.ImmutableSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

import java.util.Collection;
import java.util.Set;

/**
 * What a build has to know about blocks that aren't just placed and then done: some of what's in a schematic is worked
 * out by the game, some of it takes a click afterwards, and some blocks take more than one item
 */
final class TrickyBlocks {

    /**
     * These depend on what's around, or on what happens later. There's nothing that we could do about them by placing it differently
     */
    private static final Set<String> COMPUTED = ImmutableSet.of(
            "powered", "power", "lit", "triggered", "enabled", "extended", "locked", "attached", "disarmed", "in_wall",
            "occupied", "snowy", "distance", "persistent", "stage", "age", "moisture", "unstable", "signal_fire", "bottom",
            "has_record", "has_book", "has_bottle_0", "has_bottle_1", "has_bottle_2", "eye", "berries", "leaves", "tilt",
            "thickness", "hatch", "bites", "level", "honey_level", "charges", "bloom", "shrieking", "can_summon",
            "sculk_sensor_phase", "crafting", "cracked", "dusted", "instrument", "side_chain", "drag", "hydration", "map",
            "slot_0_occupied", "slot_1_occupied", "slot_2_occupied", "slot_3_occupied", "slot_4_occupied", "slot_5_occupied"
    );
    private static final Set<String> SIDES = ImmutableSet.of("north", "east", "south", "west", "up", "down");
    private static final IntegerProperty[] AMOUNTS = {
            BlockStateProperties.CANDLES,
            BlockStateProperties.PICKLES,
            BlockStateProperties.EGGS,
            BlockStateProperties.LAYERS,
            BlockStateProperties.FLOWER_AMOUNT,
            BlockStateProperties.SEGMENT_AMOUNT
    };

    enum Fix {
        CLICK,
        ADD,
        WATER
    }

    private TrickyBlocks() {}

    /**
     * There's no item for a pot with a flower in it, but at least the pot can be there
     */
    static BlockState placeableVersion(BlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.FARMLAND || block == Blocks.DIRT_PATH) {
            return Blocks.DIRT.defaultBlockState();
        }
        if (block instanceof AbstractCauldronBlock) {
            return Blocks.CAULDRON.defaultBlockState();
        }
        if (block instanceof FlowerPotBlock) {
            return Blocks.FLOWER_POT.defaultBlockState();
        }
        if (block instanceof CandleCakeBlock) {
            return Blocks.CAKE.defaultBlockState();
        }
        return state;
    }

    static Item itemFor(BlockState desired) {
        return placeableVersion(desired).getBlock().asItem();
    }

    /**
     * The upper half of a door, the head of a bed and so on, those are there as soon as we've placed the other half
     */
    static boolean comesWithOtherBlock(BlockState state) {
        return state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF).orElse(null) == DoubleBlockHalf.UPPER
                || state.getOptionalValue(BlockStateProperties.BED_PART).orElse(null) == BedPart.HEAD
                || state.getBlock() == Blocks.PISTON_HEAD
                || state.getBlock() == Blocks.MOVING_PISTON;
    }

    /**
     * Whether the game decides this one. If it's wrong, then breaking it and placing it again wouldn't change anything
     */
    static boolean isComputed(BlockState state, Property<?> property) {
        Block block = state.getBlock();
        String name = property.getName();
        if (COMPUTED.contains(name)) {
            return !(block instanceof LiquidBlock); // that's whether it's a source
        }
        if (SIDES.contains(name)) {
            return block instanceof CrossCollisionBlock || block instanceof WallBlock || block instanceof ChorusPlantBlock
                    || block instanceof TripWireBlock || block == Blocks.REDSTONE_WIRE;
        }
        if (name.equals("shape")) {
            return block instanceof StairBlock || block instanceof BaseRailBlock;
        }
        return property == BlockStateProperties.CHEST_TYPE; // both halves count as right, even as long as the other one is missing
    }

    /**
     * Whether we can change this with a right click
     */
    static boolean isAdjustable(BlockState state, Property<?> property) {
        Block block = state.getBlock();
        if (property == BlockStateProperties.OPEN) {
            // a copper door opens by hand, an iron door doesn't
            return block instanceof FenceGateBlock
                    || block instanceof DoorBlock && block != Blocks.IRON_DOOR
                    || block instanceof TrapDoorBlock && block != Blocks.IRON_TRAPDOOR;
        }
        return property == BlockStateProperties.DELAY
                || property == BlockStateProperties.MODE_COMPARATOR
                || property == BlockStateProperties.NOTE && block instanceof NoteBlock
                || property == BlockStateProperties.INVERTED && block instanceof DaylightDetectorBlock;
    }

    private static boolean isAmount(Property<?> property) {
        for (IntegerProperty amount : AMOUNTS) {
            if (property == amount) {
                return true;
            }
        }
        return property == BlockStateProperties.SLAB_TYPE;
    }

    /**
     * Opening a gate turns it away from whoever does it, and there's no difference between the two ways once it's closed
     */
    private static boolean sameWay(BlockState state, Property<?> property, Object first, Object second) {
        return state.getBlock() instanceof FenceGateBlock && property == BlockStateProperties.HORIZONTAL_FACING
                && ((net.minecraft.core.Direction) first).getAxis() == ((net.minecraft.core.Direction) second).getAxis();
    }

    /**
     * Whether two states of the same block differ in a way that matters here
     */
    static boolean differs(BlockState current, BlockState desired, Property<?> property) {
        Object now = current.getValue(property);
        Object wanted = desired.getValue(property);
        return !now.equals(wanted) && !isComputed(desired, property) && !sameWay(desired, property, now, wanted);
    }

    /**
     * @param ignored        names of properties that don't matter
     * @param canAddWater    whether we have what it takes to waterlog something
     * @return how to turn one into the other without breaking it. null if there's no such way, or if there's nothing to do
     */
    static Fix fix(BlockState current, BlockState desired, Collection<String> ignored, boolean canAddWater) {
        if (current.getBlock() != desired.getBlock() || comesWithOtherBlock(desired)) {
            return null;
        }
        Fix fix = null;
        for (Property<?> property : desired.getProperties()) {
            if (ignored.contains(property.getName()) || !differs(current, desired, property)) {
                continue;
            }
            if (property == BlockStateProperties.WATERLOGGED) {
                if (fix == null && canAddWater && desired.getValue(BlockStateProperties.WATERLOGGED)) {
                    fix = Fix.WATER; // last, it's easier to get to without water
                }
            } else if (isAmount(property)) {
                if (!hasLess(current, desired)) {
                    return null;
                }
                fix = Fix.ADD;
            } else if (isAdjustable(desired, property)) {
                if (fix != Fix.ADD) {
                    fix = Fix.CLICK;
                }
            } else {
                return null;
            }
        }
        return fix;
    }

    private static boolean hasLess(BlockState current, BlockState desired) {
        if (desired.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            // the upper half can be added from anywhere next to it, the lower half can't
            return current.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM && desired.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE;
        }
        for (IntegerProperty amount : AMOUNTS) {
            if (desired.hasProperty(amount)) {
                return current.getValue(amount) < desired.getValue(amount);
            }
        }
        return false;
    }

    /**
     * @param placed  what we'd get if we placed it now
     * @param ignored names of properties that don't matter
     * @return whether the rest can be done once it's there
     */
    static boolean isGoodStart(BlockState placed, BlockState desired, Collection<String> ignored) {
        if (placed.getBlock() != desired.getBlock()) {
            return false;
        }
        for (Property<?> property : desired.getProperties()) {
            if (ignored.contains(property.getName()) || property == BlockStateProperties.WATERLOGGED || isAdjustable(desired, property)) {
                continue;
            }
            if (property == BlockStateProperties.CHEST_TYPE) {
                ChestType type = placed.getValue(BlockStateProperties.CHEST_TYPE);
                if (type != ChestType.SINGLE && type != desired.getValue(BlockStateProperties.CHEST_TYPE)) {
                    return false; // that'd connect it to a different chest
                }
                continue;
            }
            if (differs(placed, desired, property) && !(isAmount(property) && hasLess(placed, desired))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Sneaking means that it stays on its own
     */
    static boolean hasToBePlacedStanding(BlockState desired) {
        return desired.hasProperty(BlockStateProperties.CHEST_TYPE) && desired.getValue(BlockStateProperties.CHEST_TYPE) != ChestType.SINGLE;
    }

    /**
     * Whether a right click might do something else than placing what we're holding
     */
    static boolean reactsToClicks(BlockState state) {
        Block block = state.getBlock();
        return block instanceof EntityBlock || block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock
                || block instanceof ButtonBlock || block instanceof LeverBlock || block instanceof DiodeBlock || block instanceof NoteBlock
                || block instanceof CraftingTableBlock || block instanceof AnvilBlock || block instanceof CakeBlock || block instanceof BedBlock
                || block instanceof StonecutterBlock || block instanceof GrindstoneBlock || block instanceof CartographyTableBlock
                || block instanceof LoomBlock || block instanceof SmithingTableBlock || block instanceof ComposterBlock
                || block instanceof RespawnAnchorBlock || block == Blocks.REDSTONE_WIRE;
    }
}
