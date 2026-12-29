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

package baritone.command.defaults;

import baritone.Baritone;
import baritone.api.IBaritone;
import baritone.api.command.Command;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;
import baritone.api.command.helpers.TabCompleteHelper;
import baritone.process.JobQueue;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class QueueCommand extends Command {

    public QueueCommand(IBaritone baritone) {
        super(baritone, "queue");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        JobQueue queue = ((Baritone) baritone).getJobQueue();
        String text = args.rawRest().trim();
        while (args.hasAny()) {
            args.get();
        }
        if (text.isEmpty() || text.equalsIgnoreCase("list")) {
            if (queue.getJobs().isEmpty()) {
                logDirect("The queue is empty. Type queue mine 64 iron then dropoff for example");
            }
            for (int i = 0; i < queue.getJobs().size(); i++) {
                logDirect((i + 1) + ". " + queue.getJobs().get(i));
            }
            return;
        }
        if (text.equalsIgnoreCase("clear")) {
            queue.onLostControl();
            logDirect("The queue is empty now, what's already going on continues");
            return;
        }
        List<String> jobs = JobQueue.split(text);
        for (String job : jobs) {
            String name = job.split("\\s+")[0];
            if (baritone.getCommandManager().getCommand(name) == null || getNames().contains(name.toLowerCase())) {
                throw new CommandInvalidStateException("There's no command called " + name + " that could be queued");
            }
        }
        queue.add(jobs);
        logDirect("Added " + jobs.size() + (jobs.size() == 1 ? " job" : " jobs") + ", " + queue.getJobs().size() + " in the queue");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper().append("list", "clear").addCommands(baritone.getCommandManager()).filterPrefix(args.getString()).stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Do several things one after another";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Runs commands one after another. The next one starts when nothing is going on anymore, and the stop command clears the queue.",
                "",
                "Something like build starts where you're standing by then, so give it a position.",
                "",
                "Usage:",
                "> queue mine 64 iron then dropoff then build house.litematic 100 64 200 - Adds three jobs",
                "> queue - Lists what's waiting",
                "> queue clear - Forgets what's waiting"
        );
    }
}
