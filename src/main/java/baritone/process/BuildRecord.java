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

package baritone.process;

import baritone.Baritone;
import baritone.api.schematic.ISchematic;
import baritone.api.schematic.MirroredSchematic;
import baritone.api.schematic.RotatedSchematic;
import baritone.api.schematic.SubstituteSchematic;
import baritone.utils.schematic.BlockSwaps;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * What was built where, so that it can be compared with the schematic later on
 *
 * @param schematic the way it is in the file. null if it has to be loaded first
 * @param file      null if it didn't come from a file
 * @param origin    the corner with the lowest coordinates
 */
public record BuildRecord(String name, ISchematic schematic, File file, Vec3i origin, Options options) {

    /**
     * How a schematic gets changed before it's built
     */
    public record Options(Rotation rotation, Mirror mirror, Map<Block, List<Block>> substitutes, Map<Block, Block> swaps) {

        public static Options fromSettings(Map<Block, Block> swaps) {
            return new Options(Baritone.settings().buildSchematicRotation.value, Baritone.settings().buildSchematicMirror.value, Baritone.settings().buildSubstitutes.value, new HashMap<>(swaps));
        }

        public Options withRotation(Rotation rotation) {
            return new Options(rotation, mirror, substitutes, swaps);
        }

        public ISchematic apply(ISchematic schematic) {
            if (!swaps.isEmpty()) {
                schematic = BlockSwaps.apply(schematic, swaps);
            }
            if (!substitutes.isEmpty()) {
                schematic = new SubstituteSchematic(schematic, substitutes);
            }
            if (mirror != Mirror.NONE) {
                schematic = new MirroredSchematic(schematic, mirror);
            }
            if (rotation != Rotation.NONE) {
                schematic = new RotatedSchematic(schematic, rotation);
            }
            return schematic;
        }
    }

    void save(Path to) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("name", name);
        properties.setProperty("file", file.getAbsolutePath());
        properties.setProperty("origin", origin.getX() + " " + origin.getY() + " " + origin.getZ());
        properties.setProperty("rotation", options.rotation.name());
        properties.setProperty("mirror", options.mirror.name());
        properties.setProperty("swaps", options.swaps.entrySet().stream()
                .map(e -> BuiltInRegistries.BLOCK.getKey(e.getKey()) + ">" + BuiltInRegistries.BLOCK.getKey(e.getValue()))
                .collect(Collectors.joining(",")));
        Files.createDirectories(to.getParent());
        try (Writer writer = Files.newBufferedWriter(to)) {
            properties.store(writer, "The last build in this world, for the repair command");
        }
    }

    static Optional<BuildRecord> load(Path from, Map<Block, List<Block>> substitutes) {
        if (!Files.exists(from)) {
            return Optional.empty();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(from)) {
            properties.load(reader);
            String[] origin = properties.getProperty("origin").split(" ");
            Map<Block, Block> swaps = new HashMap<>();
            for (String swap : properties.getProperty("swaps", "").split(",")) {
                String[] blocks = swap.split(">");
                if (blocks.length == 2) {
                    Optional<Block> to = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(blocks[1]));
                    BuiltInRegistries.BLOCK.getOptional(Identifier.parse(blocks[0])).ifPresent(block -> to.ifPresent(other -> swaps.put(block, other)));
                }
            }
            return Optional.of(new BuildRecord(
                    properties.getProperty("name"),
                    null,
                    new File(properties.getProperty("file")),
                    new Vec3i(Integer.parseInt(origin[0]), Integer.parseInt(origin[1]), Integer.parseInt(origin[2])),
                    new Options(Rotation.valueOf(properties.getProperty("rotation")), Mirror.valueOf(properties.getProperty("mirror")), substitutes, swaps)
            ));
        } catch (IOException | RuntimeException e) {
            e.printStackTrace(); // someone edited it
            return Optional.empty();
        }
    }
}
