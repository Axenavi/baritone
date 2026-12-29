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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class TreeProcessTest {

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void findsTheSapling() {
        assertEquals(Blocks.OAK_SAPLING, TreeProcess.saplingFor(Blocks.OAK_LOG));
        assertEquals(Blocks.MANGROVE_PROPAGULE, TreeProcess.saplingFor(Blocks.MANGROVE_LOG));
        assertEquals(Blocks.CRIMSON_FUNGUS, TreeProcess.saplingFor(Blocks.CRIMSON_STEM));
        assertNull(TreeProcess.saplingFor(Blocks.STRIPPED_OAK_LOG));
        assertNull(TreeProcess.saplingFor(Blocks.MUSHROOM_STEM));
        assertNull(TreeProcess.saplingFor(Blocks.STONE));
    }

    @Test
    public void takesTheWholeTreeButNotTheNextOne() {
        Map<BlockPos, BlockState> world = new HashMap<>();
        for (int y = 0; y < 5; y++) {
            world.put(new BlockPos(0, y, 0), Blocks.OAK_LOG.defaultBlockState());
            world.put(new BlockPos(4, y, 0), Blocks.OAK_LOG.defaultBlockState());
        }
        world.put(new BlockPos(1, 5, 1), Blocks.OAK_LOG.defaultBlockState()); // a branch
        Set<BlockPos> tree = TreeProcess.connected(BlockPos.ZERO, world::containsKey);
        assertEquals(6, tree.size());
        assertTrue(tree.contains(new BlockPos(1, 5, 1)));
        assertFalse(tree.contains(new BlockPos(4, 0, 0)));
    }

    @Test
    public void leavesHousesAlone() {
        Set<BlockPos> logs = Set.of(BlockPos.ZERO);
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState();
        assertFalse(TreeProcess.isNatural(logs, pos -> Blocks.AIR.defaultBlockState()));
        assertFalse(TreeProcess.isNatural(logs, pos -> leaves.setValue(LeavesBlock.PERSISTENT, true)));
        assertTrue(TreeProcess.isNatural(logs, pos -> leaves.setValue(LeavesBlock.PERSISTENT, false)));
    }
}
