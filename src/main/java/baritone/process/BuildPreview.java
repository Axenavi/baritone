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
import baritone.api.event.events.RenderEvent;
import baritone.api.schematic.ISchematic;
import baritone.api.schematic.IStaticSchematic;
import baritone.api.utils.Helper;
import baritone.api.utils.IPlayerContext;
import baritone.utils.IRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3fc;

import java.awt.Color;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Shows a schematic in the world before it's built, so that it can be moved and turned first
 */
public final class BuildPreview implements Helper, IRenderer {

    private static final int MAX_FACES = 20_000;
    private static final int MAX_VOLUME = 3_000_000;
    private static final int ALPHA = 170;
    private static final float OFFSET = 0.002F; // so that it doesn't flicker where there already is a block

    private record Face(BlockPos pos, BakedQuad quad, int color) {}

    private final Baritone baritone;
    private final IPlayerContext ctx;

    private IStaticSchematic schematic; // null when there's no preview
    private File file;
    private Level world;
    private Vec3i origin;
    private BuildRecord.Options options;
    private int width;
    private int height;
    private int length;
    private List<Face> faces;
    private List<AABB> boxes; // for blocks without a model, like chests
    private boolean incomplete; // too big to show all of it
    private Vec3i shownFrom;
    private int ticks;

    public BuildPreview(Baritone baritone) {
        this.baritone = baritone;
        this.ctx = baritone.getPlayerContext();
    }

    /**
     * @return false if the schematic couldn't be loaded
     */
    public boolean show(File file, Vec3i origin) {
        Optional<IStaticSchematic> loaded = BuilderProcess.load(file);
        if (!loaded.isPresent()) {
            return false;
        }
        this.schematic = loaded.get();
        this.file = file;
        this.world = ctx.world();
        this.origin = BuilderProcess.findCorner(schematic, origin);
        this.options = BuildRecord.Options.fromSettings(baritone.getBuilderProcess().getSwaps());
        this.ticks = 0;
        update();
        if (faces.isEmpty() && boxes.isEmpty() && !incomplete) {
            logDirect("There's nothing in " + file.getName() + " that could be shown");
        }
        return true;
    }

    public boolean isActive() {
        return schematic != null;
    }

    public void cancel() {
        schematic = null;
        faces = null;
        boxes = null;
        world = null;
    }

    public void build() {
        BuildRecord build = new BuildRecord(file.getName(), prepared(), file, origin, options);
        cancel();
        overlay("");
        baritone.getBuilderProcess().start(build, false);
        logDirect("Building " + build.name() + " at " + ChestProcess.format(BlockPos.ZERO.offset(build.origin())));
    }

    public void tick() {
        if (!isActive()) {
            return;
        }
        if (world != ctx.world() || ctx.player() == null) {
            cancel();
            return;
        }
        if (ticks++ % 20 == 0) {
            overlay("Arrows: move, Page Up/Down: height, R: turn, Enter: build, Backspace: cancel");
        }
        if (incomplete && shownFrom.distSqr(ctx.playerFeet()) > 16 * 16) {
            update();
        }
    }

    private void overlay(String text) {
        if (Minecraft.getInstance().player != null) {
            Minecraft.getInstance().player.sendOverlayMessage(Component.literal(text));
        }
    }

    /**
     * @param held whether the key has already been down before
     * @return whether the game shouldn't get to see it
     */
    public boolean keyPressed(int key, boolean held) {
        if (!isActive() || ctx.player() == null) {
            return false;
        }
        Direction forward = ctx.player().getDirection();
        switch (key) {
            case InputConstants.KEY_UP -> move(forward);
            case InputConstants.KEY_DOWN -> move(forward.getOpposite());
            case InputConstants.KEY_LEFT -> move(forward.getCounterClockWise());
            case InputConstants.KEY_RIGHT -> move(forward.getClockWise());
            case InputConstants.KEY_PAGEUP -> move(Direction.UP);
            case InputConstants.KEY_PAGEDOWN -> move(Direction.DOWN);
            case InputConstants.KEY_R -> {
                if (!held) {
                    turn();
                }
            }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                if (!held) { // it could still be down from the command
                    build();
                }
            }
            case InputConstants.KEY_BACKSPACE -> {
                if (!held) {
                    cancel();
                    overlay("Preview canceled");
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void move(Direction direction) {
        origin = origin.relative(direction);
        if (Baritone.settings().buildOnlySelection.value) {
            update();
        }
    }

    private void turn() {
        int middleX = origin.getX() + width / 2;
        int middleZ = origin.getZ() + length / 2;
        options = options.withRotation(options.rotation().getRotated(Rotation.CLOCKWISE_90));
        origin = new Vec3i(middleX - length / 2, origin.getY(), middleZ - width / 2); // around the middle
        update();
    }

    private ISchematic prepared() {
        return baritone.getBuilderProcess().applyMapArtAndSelection(origin, schematic);
    }

    private void update() {
        ISchematic shown = options.apply(prepared());
        width = shown.widthX();
        height = shown.heightY();
        length = shown.lengthZ();
        faces = new ArrayList<>();
        boxes = new ArrayList<>();
        shownFrom = ctx.playerFeet();
        incomplete = false;
        if ((long) width * height * length > MAX_VOLUME) {
            return; // only the outline
        }
        BlockState[] states = new BlockState[width * height * length];
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    BlockState current = ctx.world().getBlockState(new BlockPos(origin.getX() + x, origin.getY() + y, origin.getZ() + z));
                    if (shown.inSchematic(x, y, z, current)) {
                        BlockState state = shown.desiredState(x, y, z, current, Collections.emptyList());
                        states[(y * length + z) * width + x] = state == null || state.getBlock() instanceof AirBlock ? null : state;
                    }
                }
            }
        }
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    BlockState state = states[(y * length + z) * width + x];
                    if (state != null && !(state.getBlock() instanceof LiquidBlock)) {
                        addBlock(states, state, new BlockPos(x, y, z));
                    }
                }
            }
        }
        if (faces.size() > MAX_FACES) {
            incomplete = true;
            BlockPos from = BlockPos.ZERO.offset(shownFrom).subtract(origin);
            faces.sort(Comparator.comparingDouble(face -> face.pos.distSqr(from)));
            faces = new ArrayList<>(faces.subList(0, MAX_FACES));
        }
    }

    private void addBlock(BlockState[] states, BlockState state, BlockPos pos) {
        BlockStateModelSet models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        List<BlockStateModelPart> parts = new ArrayList<>();
        models.get(state).collectParts(RandomSource.create(state.getSeed(pos)), parts);
        boolean hasModel = false;
        for (BlockStateModelPart part : parts) {
            for (BakedQuad quad : part.getQuads(null)) {
                faces.add(new Face(pos, quad, color(state, pos, quad)));
                hasModel = true;
            }
            for (Direction side : Direction.values()) {
                List<BakedQuad> quads = part.getQuads(side);
                hasModel |= !quads.isEmpty();
                BlockState next = stateAt(states, pos.relative(side));
                if (next != null && (next.isSolidRender() || state.skipRendering(next, side))) {
                    continue; // nobody could see it
                }
                for (BakedQuad quad : quads) {
                    faces.add(new Face(pos, quad, color(state, pos, quad)));
                }
            }
        }
        if (!hasModel && boxes.size() < MAX_FACES / 10) {
            VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            boxes.add((shape.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : shape.bounds()).move(pos));
        }
    }

    private BlockState stateAt(BlockState[] states, BlockPos pos) {
        if (pos.getX() < 0 || pos.getY() < 0 || pos.getZ() < 0 || pos.getX() >= width || pos.getY() >= height || pos.getZ() >= length) {
            return null;
        }
        return states[(pos.getY() * length + pos.getZ()) * width + pos.getX()];
    }

    private int color(BlockState state, BlockPos pos, BakedQuad quad) {
        int tint = 0xFFFFFF;
        if (quad.materialInfo().isTinted()) {
            BlockTintSource source = Minecraft.getInstance().getBlockColors().getTintSource(state, quad.materialInfo().tintIndex());
            if (source != null) {
                tint = ctx.world() instanceof BlockAndTintGetter getter ? source.colorInWorld(state, getter, pos.offset(origin)) : source.color(state);
            }
        }
        // the same shading as the game has
        float light = switch (quad.direction()) {
            case UP -> 1F;
            case DOWN -> 0.5F;
            case NORTH, SOUTH -> 0.8F;
            case WEST, EAST -> 0.6F;
        };
        int red = (int) ((tint >> 16 & 0xFF) * light);
        int green = (int) ((tint >> 8 & 0xFF) * light);
        int blue = (int) ((tint & 0xFF) * light);
        return ALPHA << 24 | red << 16 | green << 8 | blue;
    }

    public void render(RenderEvent event) {
        if (!isActive() || world != ctx.world()) {
            return;
        }
        PoseStack stack = event.getModelViewStack();
        if (!faces.isEmpty()) {
            stack.pushPose();
            stack.translate(origin.getX() - renderManager.renderPosX(), origin.getY() - renderManager.renderPosY(), origin.getZ() - renderManager.renderPosZ());
            PoseStack.Pose pose = stack.last();
            BufferBuilder buffer = IRenderer.startBlockQuads();
            for (Face face : faces) {
                Vec3i normal = face.quad.direction().getUnitVec3i();
                for (int i = 0; i < 4; i++) {
                    Vector3fc vertex = face.quad.position(i);
                    long uv = face.quad.packedUV(i);
                    IRenderer.emitTexturedVertex(buffer, pose,
                            face.pos.getX() + vertex.x() + normal.getX() * OFFSET,
                            face.pos.getY() + vertex.y() + normal.getY() * OFFSET,
                            face.pos.getZ() + vertex.z() + normal.getZ() * OFFSET,
                            face.color, UVPair.unpackU(uv), UVPair.unpackV(uv),
                            normal.getX(), normal.getY(), normal.getZ());
                }
            }
            IRenderer.endBuffer(buffer, GHOST_BLOCKS);
            stack.popPose();
        }
        BufferBuilder lines = IRenderer.startLines(Color.CYAN, 0.8F);
        IRenderer.emitAABB(lines, stack, new AABB(0, 0, 0, width, height, length).move(origin.getX(), origin.getY(), origin.getZ()), OFFSET, 2F);
        for (AABB box : boxes) {
            IRenderer.emitAABB(lines, stack, box.move(origin.getX(), origin.getY(), origin.getZ()), 2F);
        }
        IRenderer.endLines(lines, false);
    }
}
