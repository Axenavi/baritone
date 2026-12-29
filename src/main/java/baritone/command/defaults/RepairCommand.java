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
import baritone.api.command.helpers.TabCompleteHelper;
import baritone.api.schematic.ISchematic;
import baritone.process.BuildRecord;
import baritone.process.BuilderProcess;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class RepairCommand extends Command {

    private final File schematicsDir;

    public RepairCommand(IBaritone baritone) {
        super(baritone, "repair");
        this.schematicsDir = new File(baritone.getPlayerContext().minecraft().gameDirectory, "schematics");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        BuilderProcess builder = ((Baritone) baritone).getBuilderProcess();
        boolean onlyCheck = args.hasAny() && args.peekString().equalsIgnoreCase("check");
        if (onlyCheck) {
            args.getString();
        }
        BuildRecord build;
        if (args.hasAny()) {
            File file = BuildCommand.findSchematic(args, schematicsDir);
            ISchematic schematic = BuilderProcess.load(file).orElseThrow(() -> new CommandInvalidStateException("Couldn't load " + file.getName()));
            build = new BuildRecord(file.getName(), schematic, file, BuildCommand.findOrigin(args, ctx.playerFeet()), BuildRecord.Options.fromSettings(builder.getSwaps()));
        } else {
            build = builder.getLastBuild().orElseThrow(() -> new CommandInvalidStateException("I don't know what was last built here. Type repair <filename> <x> <y> <z>, with where you were standing when you built it"));
        }
        int[] problems = builder.compare(build);
        if (problems[0] + problems[1] + problems[2] + problems[3] == 0) {
            logDirect(build.name() + " is just like its schematic, nothing to repair");
            return;
        }
        logDirect(build.name() + ": " + problems[0] + " missing, " + problems[1] + " wrong"
                + (problems[3] > 0 ? ", " + problems[3] + " without water" : "")
                + (problems[2] > 0 ? ", " + problems[2] + " too far away to tell" : ""));
        if (!onlyCheck) {
            builder.start(build, true);
        }
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return Stream.concat(new TabCompleteHelper().append("check").filterPrefix(args.peekString()).stream(), RelativeFile.tabComplete(args, schematicsDir));
        } else if (args.has(2)) {
            args.get();
            return args.tabCompleteDatatype(RelativeBlockPos.INSTANCE);
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Fix what's missing or wrong in a build";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Compares a build with its schematic and only fixes what's missing or wrong. What you added where the schematic is empty stays.",
                "",
                "Usage:",
                "> repair - Repairs what you last built in this world",
                "> repair check - Only tells what's missing or wrong",
                "> repair <filename> <x> <y> <z> - Repairs something else, with the same position as for the build command"
        );
    }
}
