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
import baritone.process.RecoverProcess;
import net.minecraft.core.BlockPos;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class RecoverCommand extends Command {

    public RecoverCommand(IBaritone baritone) {
        super(baritone, "recover");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        args.requireMax(0);
        RecoverProcess process = ((Baritone) baritone).getRecoverProcess();
        if (process.diedElsewhere()) {
            throw new CommandInvalidStateException("You died in a different dimension. Go there first and try again");
        }
        BlockPos pos = process.lastDeath().orElseThrow(() -> new CommandInvalidStateException("You haven't died here yet"));
        process.recover(pos);
        logDirect("Going back to where you died");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) {
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Get your things back after dying";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Walks back to where you last died and picks up what's lying around there. Items disappear five minutes after somebody gets close to them.",
                "",
                "Usage:",
                "> recover"
        );
    }
}
