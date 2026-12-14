package baritone.pathing.neural;

import baritone.api.BaritoneAPI;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Consumer;

/** Only the disposable loopback lab loads this scripted second player. */
final class CourseTag {
    private enum Stage { SETUP, WAIT, AVOID, FARTHER, RESET, COVER, CHASE }
    private static final Vec3 START=new Vec3(312.5,280,320.5);
    private final Consumer<String> command;
    private final Path console;
    private RemotePlayer other;
    private Stage stage=Stage.SETUP;
    private int ticks, hidden;
    private final int previous=BaritoneAPI.getSettings().runDistance.value;

    CourseTag(Path console, Consumer<String> command) throws IOException {
        this.console=console;
        this.command=command;
        // Rebuild only after the last timed trial. Leave the same clear ground on all sides.
        Files.writeString(console,"fill 299 279 307 325 285 333 minecraft:air\n"
                +"fill 299 279 307 325 279 333 minecraft:stone\n"
                +"tp Dev 312.5 280 320.5 0 0\n",StandardOpenOption.APPEND);
    }

    private void next(Stage s, LocalPlayer p) {
        System.out.println("SOPRANO_TAG "+stage+" ticks="+ticks+" at="+p.position()
                +" distance="+p.distanceTo(other));
        ticks=0;
        stage=s;
    }

    private void place(Vec3 pos) {
        other.setPos(pos);
        other.setOnGround(true);
    }

    boolean advance(Minecraft mc,LocalPlayer p) throws IOException {
        if (++ticks>180) throw new IllegalStateException("Tag timeout in "+stage+" at "+p.position()
                +" target="+(other==null ? null:other.position()));
        switch (stage) {
            case SETUP -> {
                if (p.position().distanceTo(START)>.08 || !p.onGround() || ticks<12) return false;
                other=new RemotePlayer(mc.level,new GameProfile(UUID.randomUUID(),"CourseRunner")) {
                    @Override public GameType gameMode() { return GameType.SURVIVAL; }
                };
                other.setId(1_800_000_001);
                place(START.add(0,0,6));
                mc.level.addEntity(other);
                var settings=BaritoneAPI.getSettings();
                settings.allowBreak.value=settings.allowPlace.value=settings.fastMode.value=false;
                settings.allowSprint.value=true;
                command.accept("#runDistance 4");
                command.accept("#run");
                next(Stage.WAIT,p);
            }
            case WAIT -> {
                if (p.position().distanceTo(START)>.35) throw new IllegalStateException("Ran from a distant player");
                if (ticks>=20) {
                    place(START.add(0,0,2));
                    next(Stage.AVOID,p);
                }
            }
            case AVOID -> {
                if (p.isSwinging()) throw new IllegalStateException("Swung during #run");
                if (p.distanceTo(other)>=4 && p.onGround() && p.getDeltaMovement().horizontalDistance()<.02) {
                    if (p.distanceTo(other)>=8) throw new IllegalStateException("Ran too far at distance 4");
                    command.accept("#runDistance 8");
                    if (BaritoneAPI.getSettings().runDistance.value!=8) throw new IllegalStateException("Distance ignored");
                    next(Stage.FARTHER,p);
                }
            }
            case FARTHER -> {
                if (p.distanceTo(other)>=8 && p.onGround()) {
                    command.accept("#stop");
                    command.accept("#runDistance "+previous);
                    place(START.add(0,0,2));
                    Files.writeString(console,"fill 311 280 321 313 284 321 minecraft:bedrock\n"
                            +"tp Dev 312.5 280 320.5 0 0\n",StandardOpenOption.APPEND);
                    next(Stage.RESET,p);
                }
            }
            case RESET -> {
                if (ticks<12 || p.position().distanceTo(START)>.1 || !p.onGround()
                        || !mc.level.getBlockState(new BlockPos(312,281,321)).is(Blocks.BEDROCK)) return false;
                if (p.hasLineOfSight(other)) throw new IllegalStateException("Missing cover");
                command.accept("#hunt");
                next(Stage.COVER,p);
            }
            case COVER -> {
                if (!p.hasLineOfSight(other)) {
                    hidden++;
                    if (p.isSwinging()) throw new IllegalStateException("Swung through cover");
                }
                if (ticks>=8) {
                    if (hidden<3) throw new IllegalStateException("Too little time behind cover");
                    place(START.add(-5,0,8));
                    next(Stage.CHASE,p);
                }
            }
            case CHASE -> {
                // Cross the original path. Staying on the old goal sends Dev the wrong way.
                if (ticks<=40) place(START.add(-5+ticks*.25,0,8));
                if (ticks>=35 && p.distanceTo(other)<3.5 && p.hasLineOfSight(other) && p.isSwinging()) {
                    command.accept("#stop");
                    mc.level.removeEntity(other.getId(),Entity.RemovalReason.DISCARDED);
                    System.out.println("SOPRANO_TAG passed hidden="+hidden+" chaseTicks="+ticks+" distance="+p.distanceTo(other));
                    return true;
                }
            }
        }
        return false;
    }
}
