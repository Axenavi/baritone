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

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

public class BuildProgressTest {

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void countsTheItemsABlockTakes() {
        assertEquals(1, BuildProgress.itemsFor(Blocks.STONE.defaultBlockState()));
        assertEquals(1, BuildProgress.itemsFor(Blocks.OAK_SLAB.defaultBlockState()));
        assertEquals(2, BuildProgress.itemsFor(Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE)));
        assertEquals(1, BuildProgress.itemsFor(Blocks.OAK_DOOR.defaultBlockState()));
        assertEquals(0, BuildProgress.itemsFor(Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)));
        assertEquals(3, BuildProgress.itemsFor(Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 3)));
        assertEquals(0, BuildProgress.itemsFor(Blocks.WATER.defaultBlockState()));
        assertEquals(0, BuildProgress.itemsFor(Blocks.AIR.defaultBlockState()));
    }

    @Test
    public void countsWhatIsDoneAndWhatIsMissing() {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BuildProgress progress = new BuildProgress(4, 1, 3);
        assertNull(progress.latest());
        assertTrue(progress.tick((x, y, z) -> z == 2 ? null : new BuildProgress.Position(z == 0 ? stone : air, x == 0)));
        BuildProgress.Count count = progress.latest();
        assertEquals(4, count.total());
        assertEquals(1, count.correct());
        assertEquals(3, count.toRemove());
        assertEquals(6, count.remaining());
        assertEquals(Map.of(Items.STONE, 1), count.missing(Map.of(Items.STONE, 2)));
        assertTrue(count.missing(Map.of(Items.STONE, 3)).isEmpty());
    }

    @Test
    public void bigBuildsTakeAFewTicks() {
        BuildProgress progress = new BuildProgress(100, 5, 100);
        BuildProgress.Source source = (x, y, z) -> new BuildProgress.Position(Blocks.STONE.defaultBlockState(), true);
        assertFalse(progress.tick(source));
        assertFalse(progress.tick(source));
        assertTrue(progress.tick(source));
        assertEquals(50_000, progress.latest().total());
    }

    @Test
    public void estimatesFromHowFastItGoes() {
        BuildProgress progress = new BuildProgress(1000, 1, 1);
        int[] tick = {0};
        for (; tick[0] < 200; tick[0]++) {
            // one block each second
            progress.tick((x, y, z) -> new BuildProgress.Position(Blocks.STONE.defaultBlockState(), x < tick[0] / 20));
        }
        assertEquals(990, progress.secondsLeft().getAsInt(), 60);
        assertFalse(new BuildProgress(1, 1, 1).secondsLeft().isPresent());
        assertEquals("less than a minute", BuildProgress.formatSeconds(59));
        assertEquals("17 min", BuildProgress.formatSeconds(990));
        assertEquals("1 h 1 min", BuildProgress.formatSeconds(3660));
    }
}
