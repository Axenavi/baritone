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
import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.command.Command;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.datatypes.ForBlockOptionalMeta;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidTypeException;
import baritone.api.utils.BlockOptionalMeta;
import baritone.api.utils.BlockOptionalMetaLookup;
import baritone.api.utils.BlockUtils;
import baritone.process.MineProcess;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class MineCommand extends Command {

    public MineCommand(IBaritone baritone) {
        super(baritone, "mine");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        int quantity = args.getAsOrDefault(Integer.class, 0);
        args.requireMin(1);
        List<MineProcess.Wanted> list = new ArrayList<>();
        List<BlockOptionalMeta> boms = new ArrayList<>();
        while (args.hasAny()) {
            Integer next = args.peekAsOrNull(Integer.class);
            if (next != null) {
                // the next thing on the list
                if (quantity <= 0 || boms.isEmpty() || next <= 0) {
                    throw new CommandInvalidTypeException(args.consumed(), "an amount and then what to mine, for everything on the list");
                }
                list.add(new MineProcess.Wanted(lookup(boms), quantity)); // it makes a copy
                boms.clear();
                quantity = args.getAs(Integer.class);
                args.requireMin(1);
                continue;
            }
            List<Block> ores = ores(args.peekString());
            if (ores.isEmpty()) {
                boms.add(args.getDatatypeFor(ForBlockOptionalMeta.INSTANCE));
            } else {
                args.getString();
                ores.forEach(ore -> boms.add(new BlockOptionalMeta(ore)));
            }
        }
        BaritoneAPI.getProvider().getWorldScanner().repack(ctx);
        if (list.isEmpty()) {
            logDirect("Mining " + MineProcess.describe(lookup(boms)));
            baritone.getMineProcess().mine(quantity, lookup(boms));
            return;
        }
        list.add(new MineProcess.Wanted(lookup(boms), quantity));
        logDirect("Mining " + list.stream().map(want -> want.amount() + " of " + MineProcess.describe(want.blocks())).collect(Collectors.joining(", ")));
        ((Baritone) baritone).getMineProcess().mine(list);
    }

    private static BlockOptionalMetaLookup lookup(List<BlockOptionalMeta> boms) {
        return new BlockOptionalMetaLookup(boms, Baritone.settings().mineDropsConsiderSilkTouch.value);
    }

    /**
     * @param name like iron or diamonds
     * @return all the ores that have it, empty if that's not the name of an ore
     */
    static List<Block> ores(String name) {
        String ore = switch (name.toLowerCase(Locale.US)) {
            case "coal", "iron", "gold", "copper", "redstone", "lapis" -> name.toLowerCase(Locale.US);
            case "diamond", "diamonds" -> "diamond";
            case "emerald", "emeralds" -> "emerald";
            default -> null;
        };
        if (ore == null) {
            return Collections.emptyList();
        }
        return Stream.of(ore + "_ore", "deepslate_" + ore + "_ore").map(BlockUtils::stringToBlockRequired).collect(Collectors.toList());
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        while (args.has(2)) {
            args.getString();
        }
        return args.tabCompleteDatatype(ForBlockOptionalMeta.INSTANCE);
    }

    @Override
    public String getShortDesc() {
        return "Mine some blocks";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "The mine command allows you to tell Baritone to search for and mine individual blocks.",
                "",
                "The specified blocks can be ores, or any other block.",
                "",
                "Also see the legitMine settings (see #set l legitMine).",
                "",
                "Usage:",
                "> mine <blocks...> - Mine blocks.",
                "> mine <n> <blocks...> - Mine blocks until you have n of their drops.",
                "> mine <n> <blocks...> <n> <blocks...> - Mine until you have enough of everything on the list.",
                "",
                "coal, iron, gold, copper, redstone, lapis, diamonds and emeralds stand for both kinds of their ore.",
                "",
                "Examples:",
                "> mine diamond_ore deepslate_diamond_ore - Mines all diamonds it can find.",
                "> mine 64 diamond_ore - Mines diamond ore until you have 64 diamonds.",
                "> mine 64 iron 32 diamonds - Mines iron and diamond ore until you have 64 raw iron and 32 diamonds."
        );
    }
}
