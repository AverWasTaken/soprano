package baritone.launch.mixins;

import baritone.pathing.neural.CourseLab;
import baritone.pathing.neural.MovementLab;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MixinMovementLab {
    @Inject(method = "tick", at = @At("TAIL"))
    private void movementLabTick(CallbackInfo callback) {
        MovementLab.tick((Minecraft) (Object) this);
        CourseLab.tick((Minecraft) (Object) this);
    }
}
