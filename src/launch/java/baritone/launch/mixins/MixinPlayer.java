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

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.event.events.RotationMoveEvent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Swimming pulls vertical speed toward the Y component of the look vector
 * before moveRelative handles horizontal input. Use the steering pitch here.
 */
@Mixin(Player.class)
public abstract class MixinPlayer {

    @ModifyExpressionValue(method = "travel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;getLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 baritone$swimLook(Vec3 original) {
        // same proguard trap as MixinEntity, "this" has to stop being a mixin before we ask what it is
        Entity self = (Entity) (Object) this;
        if (!(self instanceof LocalPlayer player)) return original;
        IBaritone baritone = BaritoneAPI.getProvider().getBaritoneForPlayer(player);
        if (baritone == null) return original;
        RotationMoveEvent event = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE,
                player.getYRot(), player.getXRot());
        baritone.getGameEventHandler().onPlayerRotationMove(event);
        if (event.getPitch() == player.getXRot() && event.getYaw() == player.getYRot()) return original;
        return Entity.calculateViewVector(event.getPitch(), event.getYaw());
    }
}
