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
import baritone.api.command.datatypes.BlockById;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;
import baritone.api.command.helpers.TabCompleteHelper;
import baritone.process.BuilderProcess;
import baritone.utils.schematic.BlockSwaps;
import net.minecraft.world.level.block.Block;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public class SwapCommand extends Command {

    public SwapCommand(IBaritone baritone) {
        super(baritone, "swap", "swaps");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        Map<Block, Block> swaps = ((Baritone) baritone).getBuilderProcess().getSwaps();
        String from = args.hasAny() ? args.getString() : "list";
        if (!args.hasAny()) {
            switch (from.toLowerCase()) {
                case "list" -> logDirect(swaps.isEmpty() ? "Nothing gets swapped. Type swap oak spruce for example" : "Swapping " + BuilderProcess.describeSwaps(swaps));
                case "clear" -> {
                    swaps.clear();
                    logDirect("Nothing gets swapped anymore");
                }
                default -> args.requireMin(1);
            }
            return;
        }
        String to = args.getString();
        args.requireMax(0);
        Map<Block, Block> found = BlockSwaps.find(from, to);
        if (found.isEmpty()) {
            throw new CommandInvalidStateException("There's nothing to swap from " + from + " to " + to);
        }
        swaps.putAll(found);
        logDirect("Swapping " + BuilderProcess.describeSwaps(found) + ". That goes for every build from now on, until you type swap clear");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return Stream.concat(new TabCompleteHelper().append("list", "clear").filterPrefix(args.peekString()).stream(), args.tabCompleteDatatype(BlockById.INSTANCE));
        }
        if (args.hasExactly(2)) {
            args.getString();
            return args.tabCompleteDatatype(BlockById.INSTANCE);
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Use different blocks than the schematic";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Builds with other blocks than the ones in the schematic.",
                "",
                "Usage:",
                "> swap <block> <block> - Use the second block instead of the first one",
                "> swap oak spruce - Everything that's made of oak gets made of spruce. Works for all kinds of wood and for colors",
                "> swap list - List the swaps",
                "> swap clear - Go back to what's in the schematic"
        );
    }
}
