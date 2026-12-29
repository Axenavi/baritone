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
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class MineAndChestTest {

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void followsTheVein() {
        BlockPos near = new BlockPos(1, 1, 1);
        BlockPos next = new BlockPos(2, 1, 1);
        BlockPos other = new BlockPos(9, 0, 0);
        List<BlockPos> vein = MineProcess.restOfVein(Arrays.asList(other, next, near), Collections.singleton(BlockPos.ZERO));
        assertEquals(Set.of(near, next), new HashSet<>(vein));
        assertTrue(MineProcess.restOfVein(Collections.singletonList(other), Collections.singleton(BlockPos.ZERO)).isEmpty());
    }

    @Test
    public void takesABitOfEverything() {
        Map<Item, Integer> needed = Map.of(Items.STONE, 1000, Items.DIRT, 1000, Items.TORCH, 5);
        Map<Item, Integer> result = BuilderProcess.shareSpace(needed, Map.of(Items.STONE, 10), 6, item -> 64);
        assertEquals(138, (int) result.get(Items.STONE));
        assertEquals(128, (int) result.get(Items.DIRT));
        assertEquals(5, (int) result.get(Items.TORCH));
    }

    @Test
    public void keepsBlocksToClimbWith() {
        Map<Item, Integer> kept = ChestProcess.keepAtLeast(Map.of(Items.COBBLESTONE, 3, Items.BREAD, 12), Collections.singletonList(Items.COBBLESTONE));
        assertEquals(64, (int) kept.get(Items.COBBLESTONE));
        assertEquals(12, (int) kept.get(Items.BREAD));
    }
}
