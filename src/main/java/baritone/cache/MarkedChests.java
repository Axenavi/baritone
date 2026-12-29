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

package baritone.cache;

import baritone.Baritone;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The chests that we may take things from and put things into, separate for each world and dimension
 */
public final class MarkedChests {

    private final Baritone baritone;
    private final List<BlockPos> chests = new ArrayList<>();
    private Path loadedFrom;

    public MarkedChests(Baritone baritone) {
        this.baritone = baritone;
    }

    public List<BlockPos> all() {
        load();
        return Collections.unmodifiableList(new ArrayList<>(chests));
    }

    /**
     * @return false if it was marked already
     */
    public boolean add(BlockPos pos) {
        load();
        if (chests.contains(pos)) {
            return false;
        }
        chests.add(pos.immutable());
        save();
        return true;
    }

    public boolean remove(BlockPos pos) {
        load();
        boolean removed = chests.remove(pos);
        if (removed) {
            save();
        }
        return removed;
    }

    public void clear() {
        load();
        chests.clear();
        save();
    }

    private void load() {
        WorldData world = (WorldData) baritone.getWorldProvider().getCurrentWorld();
        Path file = world == null ? null : world.directory.resolve("chests.txt");
        if (file == null || file.equals(loadedFrom)) {
            return;
        }
        chests.clear();
        loadedFrom = file;
        if (!Files.exists(file)) {
            return;
        }
        try {
            chests.addAll(parse(Files.readAllLines(file)));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void save() {
        if (loadedFrom == null) {
            return;
        }
        try {
            Files.createDirectories(loadedFrom.getParent());
            Files.write(loadedFrom, format(chests));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    static List<BlockPos> parse(List<String> lines) {
        List<BlockPos> result = new ArrayList<>();
        for (String line : lines) {
            String[] parts = line.trim().split(" ");
            try {
                BlockPos pos = new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                if (!result.contains(pos)) {
                    result.add(pos);
                }
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                // someone edited it, the rest is still fine
            }
        }
        return result;
    }

    static List<String> format(List<BlockPos> chests) {
        return chests.stream().map(pos -> pos.getX() + " " + pos.getY() + " " + pos.getZ()).toList();
    }
}
