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

package baritone.utils.schematic;

import baritone.api.schematic.AbstractSchematic;
import baritone.api.schematic.ISchematic;
import baritone.api.utils.BlockUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Blocks to use instead of the ones in the schematic. Unlike the buildSubstitutes setting it doesn't matter what we
 * have with us
 */
public final class BlockSwaps {

    // the same thing has a different name for some kinds of wood
    private static final List<List<String>> SAME = Arrays.asList(
            Arrays.asList("log", "stem", "block"),
            Arrays.asList("wood", "hyphae", "block"),
            Arrays.asList("leaves", "wart_block"),
            Arrays.asList("sapling", "fungus", "propagule")
    );

    private BlockSwaps() {}

    /**
     * @param from a block, or what the names of a whole family start with, like oak or white
     * @param to   same
     * @return empty if there's no such thing
     */
    public static Map<Block, Block> find(String from, String to) {
        from = from.toLowerCase(Locale.US);
        to = to.toLowerCase(Locale.US);
        Block fromBlock = BlockUtils.stringToBlockNullable(from);
        Block toBlock = BlockUtils.stringToBlockNullable(to);
        if (fromBlock != null && toBlock != null) {
            return fromBlock == toBlock || fromBlock instanceof AirBlock ? Collections.emptyMap() : Collections.singletonMap(fromBlock, toBlock);
        }
        Map<Block, Block> result = new LinkedHashMap<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            String name = BuiltInRegistries.BLOCK.getKey(block).toString();
            for (String other : otherNames(name, from, to)) {
                Block target = BlockUtils.stringToBlockNullable(other);
                if (target != null && target != block) {
                    result.put(block, target);
                    break;
                }
            }
        }
        return result;
    }

    /**
     * @param name with the namespace
     * @return what it could be called in the other family, the most likely one first
     */
    static List<String> otherNames(String name, String from, String to) {
        int colon = name.indexOf(':');
        String namespace = name.substring(0, colon + 1);
        String path = name.substring(colon + 1);
        String prefix = "";
        for (String possible : Arrays.asList("stripped_", "potted_")) {
            if (path.startsWith(possible)) {
                prefix = possible;
                path = path.substring(possible.length());
            }
        }
        if (!path.startsWith(from + "_")) {
            return Collections.emptyList();
        }
        String rest = path.substring(from.length() + 1);
        List<String> result = new ArrayList<>();
        result.add(namespace + prefix + to + "_" + rest);
        for (List<String> same : SAME) {
            if (same.contains(rest)) {
                for (String suffix : same) {
                    result.add(namespace + prefix + to + "_" + suffix);
                }
            }
        }
        return result;
    }

    public static ISchematic apply(ISchematic schematic, Map<Block, Block> swaps) {
        Map<Block, Block> copy = new HashMap<>(swaps);
        return new AbstractSchematic(schematic.widthX(), schematic.heightY(), schematic.lengthZ()) {
            @Override
            public boolean inSchematic(int x, int y, int z, BlockState currentState) {
                return schematic.inSchematic(x, y, z, currentState);
            }

            @Override
            public BlockState desiredState(int x, int y, int z, BlockState current, List<BlockState> approxPlaceable) {
                BlockState desired = schematic.desiredState(x, y, z, current, approxPlaceable);
                Block other = desired == null ? null : copy.get(desired.getBlock());
                return other == null ? desired : other.withPropertiesOf(desired);
            }

            @Override
            public void reset() {
                schematic.reset();
            }
        };
    }
}
