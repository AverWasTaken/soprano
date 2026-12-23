package adris.altoclef.util.baritone;

import java.lang.reflect.Type;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public class CachedProjectile {
    public Vec3 velocity;
    public Vec3 position;
    public double gravity;
    public Type projectileType;
    // the live one, for whoever needs more than where and how fast (a ghast ball's shooter, its id)
    public Entity entity;
}
