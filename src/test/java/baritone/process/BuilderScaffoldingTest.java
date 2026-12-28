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

import baritone.api.utils.BetterBlockPos;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BuilderScaffoldingTest {

    private static Set<BetterBlockPos> pillar(int x, int fromY, int toY) {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int y = fromY; y <= toY; y++) {
            positions.add(new BetterBlockPos(x, y, 0));
        }
        return positions;
    }

    @Test
    public void separatePillarsAreSeparateClusters() {
        Set<BetterBlockPos> positions = pillar(0, 60, 64);
        positions.addAll(pillar(2, 60, 61));
        List<List<BetterBlockPos>> clusters = BuilderScaffolding.clusters(positions);
        assertEquals(2, clusters.size());
        assertEquals(7, clusters.get(0).size() + clusters.get(1).size());
    }

    @Test
    public void stairsTouchingByACornerAreOneCluster() {
        Set<BetterBlockPos> stairs = new HashSet<>(Arrays.asList(
                new BetterBlockPos(0, 60, 0), new BetterBlockPos(1, 61, 1), new BetterBlockPos(2, 62, 0)));
        List<List<BetterBlockPos>> clusters = BuilderScaffolding.clusters(stairs);
        assertEquals(1, clusters.size());
        assertEquals(Collections.singletonList(new BetterBlockPos(2, 62, 0)), BuilderScaffolding.highest(clusters.get(0)));
    }

    @Test
    public void takesPillarsDownFromTheTop() {
        BuilderScaffolding.GoalRemove goal = new BuilderScaffolding.GoalRemove(new BetterBlockPos(0, 64, 0), 4, false);
        assertFalse("standing on it", goal.isInGoal(0, 65, 0));
        assertFalse("on the roof next to it", goal.isInGoal(1, 65, 0));
        assertTrue("where it was", goal.isInGoal(0, 64, 0));
        assertTrue("on the ground next to it", goal.isInGoal(1, 60, 0));
        assertFalse("too far down", goal.isInGoal(1, 59, 0));
        assertFalse("too far away", goal.isInGoal(1, 64, 1));
    }

    @Test
    public void canAlsoWorkFromTheRoof() {
        BuilderScaffolding.GoalRemove goal = new BuilderScaffolding.GoalRemove(new BetterBlockPos(0, 64, 0), 4, true);
        assertTrue(goal.isInGoal(1, 65, 0));
        assertFalse("still not while standing on it", goal.isInGoal(0, 65, 0));
    }
}
