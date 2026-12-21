package cadence.recorder.mixins;

import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Side-on footage of the lab's Y=280 stair arena. Registered only for CADENCE_SIDE. */
@Mixin(Camera.class)
public abstract class SideCamera {
    @Shadow private Entity entity;
    @Shadow private boolean detached;
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "calculateFov", at = @At("HEAD"), cancellable = true)
    private void fixedLens(float partialTick, CallbackInfoReturnable<Float> callback) {
        callback.setReturnValue(47.0F); // No sprint zoom.
    }

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void frameStairs(float partialTick, CallbackInfo callback) {
        // Sample the top row of the stone plateau, above both placed steps.
        // The mirror covers the normal start and its northbound face is at Z=327.
        Level level = entity.level();
        boolean mirror = level.getBlockState(new BlockPos(312, 282, 306)).is(Blocks.STONE);
        int direction = mirror ? -1 : 1;
        int face = mirror ? 327
                : level.getBlockState(new BlockPos(312, 282, 311)).is(Blocks.STONE) ? 311
                : level.getBlockState(new BlockPos(312, 282, 316)).is(Blocks.STONE) ? 316
                : level.getBlockState(new BlockPos(312, 282, 318)).is(Blocks.STONE) ? 318 : 326;

        // Track the run-up, ease to a near standstill between the steps, then
        // follow the run-out. Never follow the player's jumps or placement aim.
        double z = entity.getPosition(partialTick).z;
        double progress = (z - face) * direction;
        double center = z - direction * 4.0 * Math.tanh((progress + 3.5) / 4.0);
        detached = true;
        // Looking east from -X puts +Z on screen right. Reverse both for -Z.
        setRotation(-90.0F * direction, 12.0F);
        setPosition(312.5 - direction * 10.0, 284.5, center);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void steadyView(CameraRenderState state, DeltaTracker delta, CallbackInfo callback) {
        // Only change the frame's render state. The camera entity and player
        // options stay untouched, so picking still uses the player's eyes.
        state.isFirstPerson = false;
        OptionsRenderState options = Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState;
        options.cameraType = CameraType.THIRD_PERSON_BACK;
        options.bobView = false;
    }
}
