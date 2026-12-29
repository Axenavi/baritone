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

import baritone.process.TrickyBlocks.Fix;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.*;

public class TrickyBlocksTest {

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static BlockState state(Block block) {
        return block.defaultBlockState();
    }

    private static Fix fix(BlockState current, BlockState desired) {
        return TrickyBlocks.fix(current, desired, Collections.emptyList(), true);
    }

    @Test
    public void clicksWhatCanBeClicked() {
        assertEquals(Fix.CLICK, fix(state(Blocks.REPEATER), state(Blocks.REPEATER).setValue(BlockStateProperties.DELAY, 3)));
        assertEquals(Fix.CLICK, fix(state(Blocks.OAK_DOOR), state(Blocks.OAK_DOOR).setValue(BlockStateProperties.OPEN, true)));
        assertNull(fix(state(Blocks.IRON_DOOR), state(Blocks.IRON_DOOR).setValue(BlockStateProperties.OPEN, true)));
        assertNull(fix(state(Blocks.REPEATER), state(Blocks.REPEATER)));
    }

    @Test
    public void addsWhatIsMissing() {
        BlockState snow = state(Blocks.SNOW);
        assertEquals(Fix.ADD, fix(snow.setValue(BlockStateProperties.LAYERS, 2), snow.setValue(BlockStateProperties.LAYERS, 5)));
        assertNull(fix(snow.setValue(BlockStateProperties.LAYERS, 5), snow.setValue(BlockStateProperties.LAYERS, 2)));
        BlockState slab = state(Blocks.OAK_SLAB);
        assertEquals(Fix.ADD, fix(slab, slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE)));
        assertNull(fix(slab, slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP)));
    }

    @Test
    public void waterComesLastAndOnlyWithABucket() {
        BlockState dry = state(Blocks.OAK_STAIRS);
        BlockState wet = dry.setValue(BlockStateProperties.WATERLOGGED, true);
        assertEquals(Fix.WATER, fix(dry, wet));
        assertNull(TrickyBlocks.fix(dry, wet, Collections.emptyList(), false));
        BlockState trapdoor = state(Blocks.OAK_TRAPDOOR);
        assertEquals(Fix.CLICK, fix(trapdoor, trapdoor.setValue(BlockStateProperties.OPEN, true).setValue(BlockStateProperties.WATERLOGGED, true)));
    }

    @Test
    public void cannotTurnThingsAround() {
        BlockState repeater = state(Blocks.REPEATER);
        Direction other = repeater.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        assertNull(fix(repeater, repeater.setValue(BlockStateProperties.HORIZONTAL_FACING, other).setValue(BlockStateProperties.DELAY, 2)));
        assertNull(fix(state(Blocks.STONE), repeater));
    }

    @Test
    public void redstoneDoesNotHaveToBePowered() {
        BlockState lamp = state(Blocks.REDSTONE_LAMP);
        assertFalse(TrickyBlocks.differs(lamp, lamp.setValue(BlockStateProperties.LIT, true), BlockStateProperties.LIT));
        BlockState stairs = state(Blocks.OAK_STAIRS);
        assertTrue(TrickyBlocks.differs(stairs, stairs.setValue(BlockStateProperties.HALF, Half.TOP), BlockStateProperties.HALF));
    }

    @Test
    public void halvesComeWithTheOtherOne() {
        assertTrue(TrickyBlocks.comesWithOtherBlock(state(Blocks.OAK_DOOR).setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)));
        assertFalse(TrickyBlocks.comesWithOtherBlock(state(Blocks.OAK_DOOR)));
        assertTrue(TrickyBlocks.comesWithOtherBlock(state(Blocks.PISTON_HEAD)));
    }

    @Test
    public void chestsConnectOnlyWhenTheyShould() {
        BlockState single = state(Blocks.CHEST);
        BlockState left = single.setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT);
        assertTrue(TrickyBlocks.isGoodStart(single, left, Collections.emptyList()));
        assertFalse(TrickyBlocks.isGoodStart(left, single, Collections.emptyList()));
        assertTrue(TrickyBlocks.hasToBePlacedStanding(left));
        assertFalse(TrickyBlocks.hasToBePlacedStanding(single));
    }
}
