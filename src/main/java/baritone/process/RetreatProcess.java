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

import baritone.Baritone;
import baritone.api.pathing.goals.GoalRunAway;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.utils.BaritoneProcessHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;

import java.util.ArrayList;
import java.util.List;

/**
 * Stops whatever we're doing when we're about to die, gets away from monsters and carries on when we're better
 */
public final class RetreatProcess extends BaritoneProcessHelper {

    private static final int DANGER = 16;
    private static final int DISTANCE = 24;

    private boolean retreating;

    public RetreatProcess(Baritone baritone) {
        super(baritone);
    }

    @Override
    public boolean isActive() {
        if (ctx.player() == null || !ctx.player().isAlive() || ctx.player().isFallFlying() || ctx.player().getAbilities().invulnerable) {
            retreating = false;
            return false;
        }
        int limit = Baritone.settings().retreatHealth.value;
        float health = ctx.player().getHealth() + ctx.player().getAbsorptionAmount();
        if (retreating) {
            if (isWellAgain(health, ctx.player().getMaxHealth(), limit)) {
                retreating = false;
                logDirect("Feeling better, carrying on");
            }
        } else if (health <= limit && baritone.isDoingSomething()) {
            if (Baritone.settings().disconnectOnLowHealth.value && ctx.player().connection != null) {
                String reason = "Baritone disconnected you because you only had " + hearts(health) + " left";
                baritone.getPathingBehavior().cancelEverything();
                ctx.player().connection.getConnection().disconnect(Component.literal(reason));
                return false;
            }
            retreating = true;
            logDirect("Only " + hearts(health) + " left, backing off until you're better. Type stop to do something else");
        }
        return retreating;
    }

    static boolean isWellAgain(float health, float max, int limit) {
        return health >= Math.min(max, limit + 8);
    }

    static String hearts(float health) {
        double hearts = Math.ceil(health) / 2;
        return (hearts == Math.floor(hearts) ? String.valueOf((int) hearts) : String.valueOf(hearts)) + (hearts == 1 ? " heart" : " hearts");
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        baritone.getInputOverrideHandler().clearAllKeys();
        List<BlockPos> monsters = new ArrayList<>();
        ctx.entitiesStream()
                .filter(entity -> entity instanceof Enemy && entity instanceof LivingEntity living && living.isAlive())
                .filter(entity -> entity.distanceToSqr(ctx.player()) < DANGER * DANGER)
                .forEach(entity -> monsters.add(entity.blockPosition()));
        if (monsters.isEmpty()) {
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }
        return new PathingCommand(new GoalRunAway(DISTANCE, monsters.toArray(new BlockPos[0])), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    @Override
    public void onLostControl() {
        retreating = false;
    }

    @Override
    public String displayName0() {
        return "Backing off until your health is better";
    }

    @Override
    public double priority() {
        return -0.25; // more urgent than getting something from a chest, but not than the pause command
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
