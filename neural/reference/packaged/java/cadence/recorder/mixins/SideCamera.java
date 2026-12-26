package cadence.recorder.mixins;

import baritone.pathing.neural.AutoClutchLab;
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
        // The second row of stone excludes one-high rocks and cobblestone steps.
        // The mirror covers the normal start and its northbound face is at Z=327.
        Level level = entity.level();
        if ("catches".equals(System.getProperty("soprano.lab.courses"))) {
            detached = true;
            setRotation(-90.0F, 12.0F);
            setPosition(301.5, 281.0, 307.7);
            return;
        }
        if (System.getProperty("soprano.lab.courses", "").split(",")[0].equals("autoclutch")) {
            detached = true;
            setRotation(-90.0F, 12.0F);
            // Ride down next to a long drop and stop with the floor still in frame
            if (AutoClutchLab.tall) setPosition(300.5, Math.max(276.0, entity.getPosition(partialTick).y) + 2.5, 308.5);
            else setPosition(301.5, 281.0, 307.7);
            return;
        }
        boolean mirror = level.getBlockState(new BlockPos(312, 282, 306)).is(Blocks.STONE);
        int direction = mirror ? -1 : 1;
        int face = mirror ? 327 : 311;
        while (face < 326 && !level.getBlockState(new BlockPos(312, 281, face)).is(Blocks.STONE)) face++;

        // Track the run-up, ease to a near standstill between the steps, then
        // follow the run-out. Never follow the player's jumps or placement aim.
        double z = entity.getPosition(partialTick).z;
        double progress = (z - face) * direction;
        double center = z - direction * 4.0 * Math.tanh((progress + 3.5) / 4.0);
        detached = true;
        // Looking east from -X puts +Z on screen right. Reverse both for -Z.
        setRotation(-90.0F * direction, 12.0F);
        if (!mirror && level.getBlockState(new BlockPos(312,287,318)).is(Blocks.STONE)) {
            // Keep both the pool and the lip visible for the full ascent.
            setPosition(296.5,287.7,312.5+Math.max(0,z-318.0));
            return;
        }
        if (!mirror && level.getBlockState(new BlockPos(312, 286, 345)).is(Blocks.STONE)) {
            // Follow the hillside, not the player's vertical velocity. Interpolate
            // between adjacent terrain samples so the lens never steps up a block.
            int base = (int)Math.floor(z);
            double rise = 0;
            for (int i=-5; i<=6; i++) {
                int h = 8;
                while (h>0 && !level.getBlockState(new BlockPos(310,279+h,base+i)).is(Blocks.STONE)) h--;
                rise += h * (i==-5 ? 1-(z-base) : i==6 ? z-base : 1);
            }
            setPosition(301.0,284.4+rise/11,z-2.0);
            return;
        }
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
