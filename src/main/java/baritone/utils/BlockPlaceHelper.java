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

package baritone.utils;

import baritone.Baritone;
import baritone.api.utils.IPlayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public class BlockPlaceHelper {
    // base ticks between places caused by tick logic
    private static final int BASE_PLACE_DELAY = 1;

    private final Baritone baritone;
    private final IPlayerContext ctx;
    private int rightClickTimer;

    BlockPlaceHelper(Baritone baritone) {
        this.baritone = baritone;
        this.ctx = baritone.getPlayerContext();
    }

    public void tick(boolean rightClickRequested) {
        if (rightClickTimer > 0) {
            rightClickTimer--;
            return;
        }
        HitResult mouseOver = ctx.objectMouseOver();
        if (!rightClickRequested || ctx.player().isHandsBusy() || mouseOver == null || mouseOver.getType() != HitResult.Type.BLOCK) {
            return;
        }
        rightClickTimer = Baritone.settings().rightClickSpeed.value - BASE_PLACE_DELAY;
        for (InteractionHand hand : InteractionHand.values()) {
            Item item = ctx.player().getItemInHand(hand).getItem(); // before we use up the last one
            BlockPos clicked = ((BlockHitResult) mouseOver).getBlockPos();
            BlockPos nextToIt = clicked.relative(((BlockHitResult) mouseOver).getDirection());
            Block clickedBefore = ctx.world().getBlockState(clicked).getBlock();
            Block nextToItBefore = ctx.world().getBlockState(nextToIt).getBlock();
            InteractionResult blockResult = ctx.playerController().processRightClickBlock(ctx.player(), ctx.world(), hand, (BlockHitResult) mouseOver);
            if (item instanceof BlockItem) {
                checkPlaced(clicked, clickedBefore, ((BlockItem) item).getBlock());
                checkPlaced(nextToIt, nextToItBefore, ((BlockItem) item).getBlock());
            }
            if (blockResult instanceof InteractionResult.Fail) {
                return;
            }
            if (blockResult == InteractionResult.SUCCESS) {
                ctx.player().swing(hand, SwingAnimation.DEFAULT, false);
                return;
            }
            if (!ctx.player().getItemInHand(hand).isEmpty() && ctx.playerController().processRightClick(ctx.player(), ctx.world(), hand) == InteractionResult.SUCCESS) {
                return;
            }
        }
    }

    private void checkPlaced(BlockPos pos, Block before, Block block) {
        if (before != block && ctx.world().getBlockState(pos).getBlock() == block) {
            baritone.getBuilderProcess().onBlockPlaced(pos, block);
            baritone.getTreeProcess().onBlockPlaced(pos, block);
        }
    }
}
