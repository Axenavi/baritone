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
import baritone.api.command.datatypes.RelativeBlockPos;
import baritone.api.command.datatypes.RelativeFile;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;
import baritone.process.BuildPreview;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class PreviewCommand extends Command {

    private final File schematicsDir;

    public PreviewCommand(IBaritone baritone) {
        super(baritone, "preview");
        this.schematicsDir = new File(baritone.getPlayerContext().minecraft().gameDirectory, "schematics");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        BuildPreview preview = ((Baritone) baritone).getBuildPreview();
        if (!args.hasAny()) {
            if (!preview.isActive()) {
                args.requireMin(1);
            }
            preview.cancel();
            logDirect("Preview canceled");
            return;
        }
        File file = BuildCommand.findSchematic(args, schematicsDir);
        if (!preview.show(file, BuildCommand.findOrigin(args, ctx.playerFeet()))) {
            throw new CommandInvalidStateException("Couldn't load " + file.getName());
        }
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return RelativeFile.tabComplete(args, schematicsDir);
        } else if (args.has(2)) {
            args.get();
            return args.tabCompleteDatatype(RelativeBlockPos.INSTANCE);
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Show a schematic in the world before building it";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Shows where a schematic would go. The arrow keys move it, Page Up and Page Down change the height, R turns it, Enter starts building and Backspace cancels.",
                "",
                "Usage:",
                "> preview <filename> - Starts where you're standing",
                "> preview <filename> <x> <y> <z> - Custom position",
                "> preview - Cancels it"
        );
    }
}
