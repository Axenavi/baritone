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

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class JobQueueTest {

    @Test
    public void splitsCommands() {
        assertEquals(Arrays.asList("mine 64 iron", "dropoff", "build house 1 2 3"), JobQueue.split("mine 64 iron then dropoff; build house 1 2 3"));
        assertEquals(Arrays.asList("goto 1 2", "farm"), JobQueue.split("goto 1 2, then farm;"));
        assertEquals(Collections.singletonList("build then.litematic"), JobQueue.split("build then.litematic"));
        assertEquals(Collections.emptyList(), JobQueue.split(" ; "));
    }

    @Test
    public void saysHowManyHeartsAreLeft() {
        assertEquals("1 heart", RetreatProcess.hearts(2));
        assertEquals("2.5 hearts", RetreatProcess.hearts(4.2f));
        assertEquals("3 hearts", RetreatProcess.hearts(6));
    }

    @Test
    public void waitsUntilThereIsEnoughHealth() {
        assertFalse(RetreatProcess.isWellAgain(7, 20, 6));
        assertTrue(RetreatProcess.isWellAgain(14, 20, 6));
        assertTrue(RetreatProcess.isWellAgain(10, 10, 6));
    }
}
