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
import baritone.process.ChestProcess;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class DropOffCommand extends Command {

    public DropOffCommand(IBaritone baritone) {
        super(baritone, "dropoff");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        args.requireMax(0);
        Baritone baritone = (Baritone) this.baritone;
        ChestProcess process = baritone.getChestProcess();
        if (process.getChests().all().isEmpty()) {
            throw new CommandInvalidStateException("No chests are marked. Look at one and type chest");
        }
        process.dropOff(baritone.getMineProcess().itemsToKeep(), null, moved -> logDirect(moved.isEmpty() ? "Nothing was put away" : "Done, put away " + moved.values().stream().mapToInt(i -> i).sum() + " items"));
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) {
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Put what you mined into the marked chests";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Goes to the marked chests and puts away what you got since you last started mining. If you haven't been mining, it puts away everything that isn't on your hotbar. Tools and armor always stay with you, and a stack of blocks to climb and bridge with too.",
                "",
                "Mark chests with the chest command.",
                "",
                "Usage:",
                "> dropoff"
        );
    }
}
