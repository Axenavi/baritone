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

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Counts how much of a build is there and what it still takes. A bit of it every tick, since builds can be huge.
 */
public final class BuildProgress {

    private static final int POSITIONS_PER_TICK = 20_000;
    private static final int TICKS_BETWEEN_COUNTS = 20;
    private static final int TICKS_TO_AVERAGE = 20 * 60;
    private static final int TICKS_BEFORE_ESTIMATE = 20 * 5;
    private static final IntegerProperty[] AMOUNTS = {
            BlockStateProperties.CANDLES,
            BlockStateProperties.PICKLES,
            BlockStateProperties.EGGS,
            BlockStateProperties.LAYERS,
            BlockStateProperties.FLOWER_AMOUNT,
            BlockStateProperties.SEGMENT_AMOUNT
    };

    /**
     * What's wanted at a position and what's there
     */
    @FunctionalInterface
    public interface Source {

        /**
         * @return null if this position isn't part of the build
         */
        Position get(int x, int y, int z);
    }

    public record Position(BlockState desired, boolean correct) {}

    /**
     * @param total    how many blocks the build has
     * @param correct  how many of them are there
     * @param toRemove how many blocks are in the way
     * @param needed   the items for what isn't there yet
     */
    public record Count(int total, int correct, int toRemove, Map<Item, Integer> needed) {

        public int remaining() {
            return total - correct + toRemove;
        }

        /**
         * @param have how many of an item we have
         * @return what we'd still have to get
         */
        public Map<Item, Integer> missing(Map<Item, Integer> have) {
            Map<Item, Integer> missing = new LinkedHashMap<>();
            needed.entrySet().stream()
                    .sorted(Map.Entry.<Item, Integer>comparingByValue().reversed())
                    .forEach(e -> {
                        int amount = e.getValue() - have.getOrDefault(e.getKey(), 0);
                        if (amount > 0) {
                            missing.put(e.getKey(), amount);
                        }
                    });
            return missing;
        }
    }

    private final int widthX;
    private final int heightY;
    private final int lengthZ;

    private long next;
    private int total;
    private int correct;
    private int toRemove;
    private Map<Item, Integer> needed = new LinkedHashMap<>();

    private Count latest;
    private int waiting;
    private int now;
    private final Deque<int[]> history = new ArrayDeque<>(); // tick, remaining

    public BuildProgress(int widthX, int heightY, int lengthZ) {
        this.widthX = widthX;
        this.heightY = heightY;
        this.lengthZ = lengthZ;
    }

    /**
     * @return whether this finished a count
     */
    public boolean tick(Source source) {
        now++;
        if (waiting > 0) {
            waiting--;
            return false;
        }
        long size = (long) widthX * heightY * lengthZ;
        long end = Math.min(size, next + POSITIONS_PER_TICK);
        for (; next < end; next++) {
            int x = (int) (next % widthX);
            int z = (int) (next / widthX % lengthZ);
            int y = (int) (next / widthX / lengthZ);
            Position position = source.get(x, y, z);
            if (position != null) {
                add(position);
            }
        }
        if (next < size) {
            return false;
        }
        latest = new Count(total, correct, toRemove, Collections.unmodifiableMap(needed));
        history.addLast(new int[]{now, latest.remaining()});
        while (history.size() > 2 && now - history.peekFirst()[0] > TICKS_TO_AVERAGE) {
            history.removeFirst();
        }
        next = 0;
        total = 0;
        correct = 0;
        toRemove = 0;
        needed = new LinkedHashMap<>();
        waiting = TICKS_BETWEEN_COUNTS;
        return true;
    }

    private void add(Position position) {
        BlockState desired = position.desired();
        if (desired.getBlock() instanceof AirBlock) {
            if (!position.correct()) {
                toRemove++;
            }
            return;
        }
        total++;
        if (position.correct()) {
            correct++;
            return;
        }
        int amount = itemsFor(desired);
        if (amount > 0) {
            needed.merge(TrickyBlocks.itemFor(desired), amount, Integer::sum);
        }
    }

    /**
     * @return how many items it takes to place this, 0 if it comes with another block or there's no item for it
     */
    static int itemsFor(BlockState state) {
        if (state.getBlock() instanceof AirBlock || state.getBlock() instanceof LiquidBlock || TrickyBlocks.itemFor(state) == Items.AIR) {
            return 0;
        }
        if (TrickyBlocks.comesWithOtherBlock(state)) {
            return 0;
        }
        if (state.getOptionalValue(BlockStateProperties.SLAB_TYPE).orElse(null) == SlabType.DOUBLE) {
            return 2;
        }
        for (IntegerProperty amount : AMOUNTS) {
            if (state.hasProperty(amount)) {
                return state.getValue(amount);
            }
        }
        return 1;
    }

    /**
     * @return the latest count, null if the first one isn't done yet
     */
    public Count latest() {
        return latest;
    }

    /**
     * Goes by how fast it went in the last minute
     *
     * @return how many seconds are left, empty if there's no telling yet
     */
    public OptionalInt secondsLeft() {
        if (history.size() < 2) {
            return OptionalInt.empty();
        }
        int ticks = history.peekLast()[0] - history.peekFirst()[0];
        int done = history.peekFirst()[1] - history.peekLast()[1];
        if (ticks < TICKS_BEFORE_ESTIMATE || done <= 0) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) Math.min(Integer.MAX_VALUE, Math.ceil((double) latest.remaining() * ticks / done / 20)));
    }

    public static String formatSeconds(int seconds) {
        if (seconds < 60) {
            return "less than a minute";
        }
        int minutes = (int) Math.round(seconds / 60D);
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }
}
