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

package baritone.cache;

import net.minecraft.core.BlockPos;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class MarkedChestsTest {

    @Test
    public void readsWhatItWrote() {
        List<BlockPos> chests = Arrays.asList(new BlockPos(1, -60, 3), new BlockPos(-4, 5, 6));
        assertEquals(chests, MarkedChests.parse(MarkedChests.format(chests)));
    }

    @Test
    public void skipsBrokenLines() {
        assertEquals(Arrays.asList(new BlockPos(1, 2, 3)), MarkedChests.parse(Arrays.asList("", "1 2", "a b c", "1 2 3", "1 2 3")));
    }
}
