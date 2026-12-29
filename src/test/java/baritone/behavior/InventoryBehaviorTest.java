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

package baritone.behavior;

import org.junit.Test;

import java.util.OptionalInt;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.Assert.*;

public class InventoryBehaviorTest {

    private static final long[] LAST_USED = {9, 4, 8, 2, 7, 3, 6, 5, 1};

    @Test
    public void emptySlotsComeFirst() {
        assertEquals(OptionalInt.of(4), InventoryBehavior.slotToSwapOut(i -> i == 4 || i == 6, LAST_USED, i -> false));
    }

    @Test
    public void swapsOutWhatWasUnusedForTheLongestTime() {
        assertEquals(OptionalInt.of(8), InventoryBehavior.slotToSwapOut(i -> false, LAST_USED, i -> false));
    }

    @Test
    public void leavesAloneWhatIsStillNeeded() {
        assertEquals(OptionalInt.of(5), InventoryBehavior.slotToSwapOut(i -> i == 4, LAST_USED, i -> i == 8 || i == 3 || i == 4));
        assertEquals(OptionalInt.empty(), InventoryBehavior.slotToSwapOut(i -> true, LAST_USED, i -> true));
    }

    @Test
    public void swapsEverythingBackInAFewMoves() {
        Random random = new Random(5);
        int[] cameFrom = IntStream.range(0, 36).toArray();
        for (int i = 0; i < 500; i++) {
            swap(cameFrom, 9 + random.nextInt(27), random.nextInt(9));
        }
        int moves = 0;
        int[] next;
        while ((next = InventoryBehavior.nextSwapBack(cameFrom, (slot, hotbar) -> true)) != null) {
            swap(cameFrom, next[0], next[1]);
            assertTrue(++moves <= 9);
        }
        for (int i = 0; i < 9; i++) {
            assertEquals(i, cameFrom[i]);
        }
    }

    @Test
    public void leavesSlotsAloneIfTheirItemIsGone() {
        int[] cameFrom = IntStream.range(0, 36).toArray();
        swap(cameFrom, 20, 3);
        assertNull(InventoryBehavior.nextSwapBack(cameFrom, (slot, hotbar) -> false));
        assertArrayEquals(new int[]{20, 3}, InventoryBehavior.nextSwapBack(cameFrom, (slot, hotbar) -> true));
    }

    private static void swap(int[] slots, int a, int b) {
        int x = slots[a];
        slots[a] = slots[b];
        slots[b] = x;
    }
}
