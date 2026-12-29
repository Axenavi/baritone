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
import baritone.api.event.events.TickEvent;
import baritone.api.event.listener.AbstractGameEventListener;
import baritone.api.process.PathingCommand;
import baritone.utils.BaritoneProcessHelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Commands that run one after another. It never controls anything itself, it's only a process so that it gets to know when
 * everything is cancelled.
 */
public final class JobQueue extends BaritoneProcessHelper implements AbstractGameEventListener {

    private static final int IDLE_TICKS = 10; // some take a moment until they start

    private final List<String> jobs = new ArrayList<>();
    private int idleTicks;
    private boolean starting; // some commands cancel what was going on before

    public JobQueue(Baritone baritone) {
        super(baritone);
        baritone.getGameEventHandler().registerEventListener(this);
    }

    /**
     * @return the commands in there, without the prefix
     */
    public static List<String> split(String text) {
        return Arrays.stream(text.split("\\s*;\\s*|,?\\s+then\\s+"))
                .map(String::trim)
                .filter(job -> !job.isEmpty())
                .collect(Collectors.toList());
    }

    public void add(List<String> more) {
        jobs.addAll(more);
        idleTicks = IDLE_TICKS; // the first one can start right away
    }

    public List<String> getJobs() {
        return Collections.unmodifiableList(jobs);
    }

    @Override
    public void onTick(TickEvent event) {
        if (event.getType() == TickEvent.Type.OUT || jobs.isEmpty() || ctx.player() == null || !ctx.player().isAlive()) {
            return;
        }
        if (baritone.isDoingSomething()) {
            idleTicks = 0;
            return;
        }
        if (idleTicks++ < IDLE_TICKS) {
            return;
        }
        idleTicks = 0;
        String job = jobs.remove(0);
        logDirect("Next job: " + job + (jobs.isEmpty() ? "" : ", " + jobs.size() + " more after that"));
        starting = true;
        try {
            baritone.getCommandManager().execute(job);
        } finally {
            starting = false;
        }
    }

    @Override
    public boolean isActive() {
        return false;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        throw new IllegalStateException("never active");
    }

    @Override
    public void onLostControl() {
        if (!starting) {
            jobs.clear();
        }
    }

    @Override
    public String displayName0() {
        return "Job queue";
    }
}
