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

package baritone.utils.schematic;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.*;

public class BlockSwapsTest {

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void swapsSingleBlocks() {
        assertEquals(Collections.singletonMap(Blocks.STONE, Blocks.DIRT), BlockSwaps.find("stone", "dirt"));
        assertTrue(BlockSwaps.find("stone", "stone").isEmpty());
        assertTrue(BlockSwaps.find("nothing", "like_this").isEmpty());
    }

    @Test
    public void swapsWholeFamilies() {
        Map<Block, Block> swaps = BlockSwaps.find("oak", "crimson");
        assertEquals(Blocks.CRIMSON_PLANKS, swaps.get(Blocks.OAK_PLANKS));
        assertEquals(Blocks.CRIMSON_STEM, swaps.get(Blocks.OAK_LOG));
        assertEquals(Blocks.STRIPPED_CRIMSON_STEM, swaps.get(Blocks.STRIPPED_OAK_LOG));
        assertFalse(swaps.containsKey(Blocks.DARK_OAK_PLANKS));
        assertFalse(swaps.containsKey(Blocks.STONE));
    }
}
