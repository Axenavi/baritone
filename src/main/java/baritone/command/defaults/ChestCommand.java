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
import baritone.api.command.exception.CommandInvalidTypeException;
import baritone.api.command.helpers.TabCompleteHelper;
import baritone.cache.MarkedChests;
import baritone.process.ChestProcess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public class ChestCommand extends Command {

    public ChestCommand(IBaritone baritone) {
        super(baritone, "chest", "chests");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        MarkedChests chests = ((Baritone) baritone).getChestProcess().getChests();
        String action = args.hasAny() ? args.getString().toLowerCase() : "add";
        args.requireMax(0);
        switch (action) {
            case "add" -> {
                BlockPos pos = lookedAt();
                BlockState state = ctx.world().getBlockState(pos);
                boolean otherHalf = ChestProcess.otherHalf(pos, state).filter(chests.all()::contains).isPresent();
                if (otherHalf || !chests.add(pos)) {
                    logDirect("That chest is marked already");
                } else {
                    logDirect("Marked the chest at " + ChestProcess.format(pos) + ". It gets used to restock while building and to empty the inventory while mining");
                }
            }
            case "remove" -> {
                BlockPos pos = lookedAt();
                Optional<BlockPos> otherHalf = ChestProcess.otherHalf(pos, ctx.world().getBlockState(pos));
                if (chests.remove(pos) || otherHalf.isPresent() && chests.remove(otherHalf.get())) {
                    logDirect("That chest isn't marked anymore");
                } else {
                    logDirect("That chest wasn't marked");
                }
            }
            case "clear" -> {
                chests.clear();
                logDirect("No chests are marked anymore");
            }
            case "list" -> {
                if (chests.all().isEmpty()) {
                    logDirect("No chests are marked. Look at one and type chest");
                }
                chests.all().forEach(pos -> logDirect("Chest at " + ChestProcess.format(pos)));
            }
            default -> throw new CommandInvalidTypeException(args.consumed(), "add, remove, list or clear");
        }
    }

    private BlockPos lookedAt() throws CommandException {
        return ctx.getSelectedBlock()
                .filter(pos -> ChestProcess.isChest(ctx.world().getBlockState(pos)))
                .orElseThrow(() -> new CommandInvalidStateException("Look at a chest, barrel or shulker box first"));
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper().append("add", "remove", "list", "clear").filterPrefix(args.getString()).stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Mark chests to restock from and to put things into";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "When a build runs out of blocks, it gets more from the marked chests and carries on. When your inventory is full while mining, it puts what it mined into them.",
                "",
                "Usage:",
                "> chest - Mark the chest, barrel or shulker box you're looking at",
                "> chest remove - Unmark the one you're looking at",
                "> chest list - List the marked chests",
                "> chest clear - Unmark all of them"
        );
    }
}
