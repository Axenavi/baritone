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

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.*;

public class BuilderProcessTest {

    private static final BlockPos FEET = new BlockPos(5, 1, 2);
    private static final double EYES = 1.27;
    private static final Vec3 AIM = new Vec3(4.5, 0.75, 2); // side of a wall, one block over and one down

    @Test
    public void whereWeStandIsInTheWay() {
        assertTrue(BuilderProcess.isInTheWay(FEET, FEET, EYES, AIM));
        assertTrue(BuilderProcess.isInTheWay(FEET.above(), FEET, EYES, AIM));
    }

    @Test
    public void whatWeLookThroughIsInTheWay() {
        assertTrue(BuilderProcess.isInTheWay(new BlockPos(4, 1, 2), FEET, EYES, AIM));
    }

    @Test
    public void whatWeStandOnOrPlaceAgainstIsNot() {
        assertFalse(BuilderProcess.isInTheWay(FEET.below(), FEET, EYES, AIM));
        assertFalse(BuilderProcess.isInTheWay(new BlockPos(4, 0, 1), FEET, EYES, AIM));
        assertFalse(BuilderProcess.isInTheWay(FEET.above(2), FEET, EYES, AIM));
    }
}
