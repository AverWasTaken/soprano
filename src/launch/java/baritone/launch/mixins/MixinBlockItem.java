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

package baritone.launch.mixins;

import adris.altoclef.util.helpers.OwnPlacementGate;
import baritone.altoclef.AltoClefBridge;
import baritone.utils.accessor.IBlockItem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
public abstract class MixinBlockItem implements IBlockItem {

    @Shadow
    protected abstract BlockState getPlacementState(BlockPlaceContext context);

    // virtual call, so a torch item runs StandingAndWallBlockItem's override and can come out as a wall torch
    @Override
    public BlockState baritone$placementState(BlockPlaceContext context) {
        return this.getPlacementState(context);
    }

    @Inject(
            method = "place",
            at = @At("HEAD")
    )
    private void altoclef$beforePlace(final BlockPlaceContext context, final CallbackInfoReturnable<InteractionResult> cir) {
        if (isLocalPlacement(context)) {
            OwnPlacementGate.begin(context.getClickedPos());
        }
    }

    @Inject(
            method = "place",
            at = @At("RETURN")
    )
    private void altoclef$afterPlace(final BlockPlaceContext context, final CallbackInfoReturnable<InteractionResult> cir) {
        if (isLocalPlacement(context)) {
            OwnPlacementGate.end();
        }
    }

    // only the local client's own place call; another player's placement arrives as a packet, not through our BlockItem
    private static boolean isLocalPlacement(BlockPlaceContext context) {
        return context.getLevel().isClientSide() && context.getPlayer() == Minecraft.getInstance().player;
    }
}
