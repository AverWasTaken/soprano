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
import baritone.pathing.path.PathExecutor;
import baritone.utils.ExperimentalMovement;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.tags.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

@Mixin(Entity.class)
public class MixinEntity {

    @Unique
    private static final MethodHandle CAN_START_SWIMMING = resolveCanStartSwimming();

    @Unique
    private static MethodHandle resolveCanStartSwimming() {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodType type = MethodType.methodType(boolean.class);
        try {
            return lookup.findVirtual(Entity.class, "canStartSwimming", type);
        } catch (NoSuchMethodException e) {
            return null; // no NeoForge or LexForge
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    // Like the sprint impulse in jumpFromGround, vanilla only needs the steering yaw
    // to rotate the input vector. Leave the player's view alone throughout travel.
    @ModifyExpressionValue(method = "moveRelative", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getYRot()F"))
    private float baritone$moveYaw(float yaw) {
        // go through Entity first. proguard knows no MixinEntity is ever a LocalPlayer, so asking "this" directly
        // compiles to "return yaw" and the release jar walks wherever the camera happens to point
        Entity self = (Entity) (Object) this;
        if (!(self instanceof LocalPlayer player)) return yaw;
        IBaritone baritone = BaritoneAPI.getProvider().getBaritoneForPlayer(player);
        if (baritone == null) return yaw;
        RotationMoveEvent event = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE, yaw, player.getXRot());
        baritone.getGameEventHandler().onPlayerRotationMove(event);
        return event.getYaw();
    }

    // neoforge swaps the eye check here for its own canStartSwimming, so there's nothing to grab and the whole game
    // refused to start. allowSwimStartNeo below grabs neo's call instead, the group only needs one of them to land.
    // 26.4 asks isEyeInFluid(SWIMMABLE) instead of isUnderWater(), the swimmable tag is just water so it's the same check
    @Redirect(
            method = "updateSwimming",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"
            ),
            require = 0
    )
    // With LexForge both redirectors will fire. The results of both calls are or-ed and
    // we do the same in both redirects, so this is correct, albeit a bit silly.
    @Group(name="allowSwimStart", min=1, max=2)
    private boolean allowSwimStart(Entity self, TagKey<Fluid> fluid) {
        return overrideAllowSimming(self) || self.isEyeInFluid(fluid);
    }

    @Redirect(
            method = "updateSwimming",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;canStartSwimming()Z"
            )
    )
    @Group(name="allowSwimStart")
    private boolean allowSwimStartNeo(Entity self) throws Throwable {
        return overrideAllowSimming(self) || (boolean) CAN_START_SWIMMING.invokeExact(self);
    }

    @Unique
    private boolean overrideAllowSimming(Entity self) {
        // vanilla only latches the swim state once the eye is underwater, which at the surface means
        // bobbing around waiting for gravity (water sink speed is 0.005/tick, it takes forever).
        // while baritone is actively swimming, pretend the eye is already under so the swim state
        // latches immediately and the pitch steering dives right away
        if (LocalPlayer.class.isInstance(self)) {
            IBaritone baritone = BaritoneAPI.getProvider().getBaritoneForPlayer((LocalPlayer) self);
            if (baritone != null && ExperimentalMovement.allowSwimming()
                    && baritone.getPathingBehavior().isPathing()
                    && self.isInWater() && self.isSprinting()) {
                // Cadence predicts vanilla wading from measured fluid depth.
                // Latching the low swimming pose here can strand it on the
                // first wet tick of a planned, ankle-deep crossing.
                return !(baritone.getPathingBehavior().getCurrent() instanceof PathExecutor current
                        && current.usingCadence());
            }
        }
        return false;
    }
}
