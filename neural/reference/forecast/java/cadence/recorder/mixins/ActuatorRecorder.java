package cadence.recorder.mixins;

import baritone.api.utils.Rotation;
import baritone.pathing.neural.Body;
import baritone.pathing.neural.Keys;
import baritone.pathing.neural.MotionGuard;
import baritone.pathing.neural.MotionSim;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

/** Predict the result of the final guarded keys before the connected player moves.
 * Inspect the common key writer so every applied decision is counted once.
 * The injected code and its timing overhead are absent from all speed trials. */
@Mixin(targets = "baritone.pathing.path.CadenceDriver", remap = false)
public abstract class ActuatorRecorder {
    @Shadow @Final private MotionGuard guard;
    @Shadow private Keys sent;
    @Shadow private List<Vec3> projection;

    @Inject(method = "send",
            at = @At("RETURN"), remap = false)
    private void predictCadence(Body before, Keys original, Keys effective, Rotation desired,
                                String action, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ()) return;
        var player = Minecraft.getInstance().player;
        Body b = before.copy();
        MotionSim simulator = new MotionSim(((GuardView)(Object)guard).cadence$world());
        simulator.reset(b);
        if (!sent.sprint()) b.sprint = false;
        simulator.step(sent, player.getYRot());
        StringBuilder line=new StringBuilder("CADENCE_PROJECTION ").append(player.tickCount);
        for (Vec3 p:projection) line.append(' ').append(p.x).append(' ').append(p.y).append(' ').append(p.z);
        System.out.println(line);
        System.out.println("CADENCE_FORECAST " + player.tickCount + " " + b.x + " " + b.y + " " + b.z
                + " " + b.vx + " " + b.vy + " " + b.vz + " " + b.ground + " " + b.sprint
                + " " + sent.forward() + " " + sent.left() + " " + sent.jump() + " " + sent.sneak()
                + " " + sent.yaw() + " " + (before.ground && !b.ground && sent.jump() && b.y > before.y)
                + " " + before.walkSpeed + " " + before.sprint + " " + sent.sprint());
    }
}
