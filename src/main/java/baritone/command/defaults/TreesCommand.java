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
import baritone.api.utils.BlockUtils;
import net.minecraft.world.level.block.Block;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

public class TreesCommand extends Command {

    public TreesCommand(IBaritone baritone) {
        super(baritone, "trees", "tree");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        Block type = null;
        int range = 0;
        boolean keepGoing = false;
        while (args.hasAny()) {
            if (args.is(Integer.class)) {
                range = args.getAs(Integer.class);
                continue;
            }
            String word = args.getString().toLowerCase(Locale.US);
            if (word.equals("farm")) {
                keepGoing = true;
                continue;
            }
            type = BlockUtils.stringToBlockNullable(word + "_log");
            if (type == null) {
                type = BlockUtils.stringToBlockNullable(word + "_stem");
            }
            if (type == null) {
                throw new CommandInvalidStateException("I don't know any trees called " + word);
            }
        }
        ((Baritone) baritone).getTreeProcess().chop(type, range, keepGoing);
        logDirect(keepGoing ? "Running a tree farm" : "Chopping trees");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        while (args.has(2)) {
            args.getString();
        }
        return new TabCompleteHelper().append("farm", "oak", "birch", "spruce", "jungle", "acacia", "dark_oak", "cherry", "mangrove", "pale_oak").filterPrefix(args.getString()).stream();
    }

    @Override
    public String getShortDesc() {
        return "Chop whole trees and plant new ones";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Chops whole trees, picks up what they drop and plants saplings where they were. Logs without real leaves next to them, like in a house, are left alone.",
                "",
                "When the inventory is full it's put into the marked chests, see the chest command.",
                "",
                "Usage:",
                "> trees - Chops every tree it can find",
                "> trees farm - Same, but waits for the new ones to grow and goes on until you stop it",
                "> trees oak - Only one kind of tree",
                "> trees 32 - Only trees within 32 blocks",
                "> trees farm birch 32 - All of that together"
        );
    }
}
