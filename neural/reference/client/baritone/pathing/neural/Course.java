package baritone.pathing.neural;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.VineBlock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Built tracks on a sky platform and unedited terrain in fixed 26.4 lab worlds. */
enum Course {
    FLAT(0, 0, 32), SPRINT(0, 0, 32), BEND(9, 0, 20), CAVE(0, 0, 26), STEPS(0, 0, 22),
    STAIRS(0, 4, 20), ICE(0, 0, 24), BOOTS(0, 0, 25), SLAB(0, 0, 16),
    EDGE(0, 0, 18), LAVA(0, 0, 20), GAP(0, 0, 21), ICESTOP(0, 0, 19),
    LONGGAP(0, 0, 23), TUNNEL(0, 0, 30), CHAIN(0, 0, 58), HANDOFF(0, 0, 25),
    GROTTO(272,9,314,278,8,338,8), RAVINE(278,8,338,316,19,344,8),
    KARST(261,10,292,279,-2,273,-4), VEIN(279,-2,273,309,14,288,-3),
    DEEPSLATE(334,-46,322,329,-49,296,-50), BASIN(329,-49,296,344,-48,266,-52),
    CRAWL(344,-48,266,326,-45,279,-49), GALLERY(290,-38,309,275,-40,337,-44),
    SWITCHBACK(275,-40,337,270,-33,358,-41), SHAFT(340,-8,292,361,-21,313,-22),
    SPEED(0,0,32), SLOWNESS(0,0,25), BOOST(0,0,24), FLOAT(0,0,24), NOSPRINT(0,0,25),
    SOULSAND(0,0,25), SLIME(0,0,25), HONEY(0,0,25), WATER(0,0,25), DEPTH(0,0,25),
    // A separate seed, kept out of the development suite and training.
    RIFT(303,-24,271,292,-20,303,-24), SPINE(292,-20,303,284,-10,340,-22),
    SHELF(284,-10,340,279,-7,350,-11), FOLD(345,-21,336,349,-25,331,-26),
    LIMESTONE(349,-25,331,362,-28,309,-28), RISE(291,1,349,311,6,347,1),
    PASSAGE(311,6,347,329,6,335,6), SLOPE(335,-17,360,359,-23,362,-23),
    CHUTE(339,-3,334,362,-14,347,-14), VAULT(331,-33,293,344,-32,317,-34),
    CHIMNEY(280,23,311,286,30,299,23), ROOM(299,-5,338,306,-5,328,-5),
    CLEFT(347,-31,316,362,-29,315,-32), DESCENT(303,-30,338,311,-35,357,-35),
    SCREE(334,-16,330,346,-21,318,-21), ARCH(273,23,347,279,24,360,23),
    // Same 26.4 cave and starting position as test lanes 1337 and 421.
    STAIRTURN(416,-18,330,407,-17,335,-19), STAIRSUMMIT(416,-18,330,405,-16,335,-19),
    REVISIT,
    ENDURANCE(12,0,0),
    MINE(0,0,31), BRIDGE(0,0,31), LADDER(0,4,31),
    // Long walks in a separate world, picked by geometry before playing.
    // Only the two endpoints are supplied to Soprano. See expedition.py.
    OUTCROP(329,-52,345,359,-31,300,-52), FAULT(408,4,403,361,-19,390,-25),
    SQUEEZE(330,-37,337,334,-44,390,-44), HORSESHOE(377,32,365,404,30,392,23),
    TRAVERSE(306,-4,405,292,5,302,-7), CROSSCUT(335,-24,336,387,-21,347,-33),
    UNDULATION(324,-35,342,340,-40,281,-53), NARROWS(420,-34,401,367,-41,368,-44),
    // Separate high-speed tests. Long approaches, surface changes, a turn
    // on a narrow bridge and a precise stop with no floor past the finish.
    LONGSTONE(0,0,52), LONGFLOAT(0,0,52), LONGPACK(0,0,52), LONGBLUE(0,0,52),
    LONGFROST(0,0,52), BLUEBOOST(0,0,52), BLUEFLOAT(0,0,52), BLUEROOF(0,0,52),
    FREEZING(0,0,52), MELTING(0,0,52), ICEBEND(10,0,39), ICEEDGE(0,0,42),
    // Diagnostic shapes from challenge_validation. Keep them out of the
    // regular suite and the independent straightaway measurements.
    SLIMEGAPS(0,0,23), GLACIER(0,0,32), GLACIERWIDE(0,0,23),
    // Transfer checks for the last turn. The runout, first turn direction,
    // friction, headroom and effects vary separately from the regressions.
    TURNLEFT(0,0,29), TURNRIGHT(0,0,29), TURNPACK(0,0,22),
    TURNSPEED(0,0,32), TURNBOOST(0,0,37), TURNLOW(0,0,38),
    // Server and command changes after a real path is in flight. Separate
    // from timing trials because the server console has a variable delay.
    BARRIER(0,0,31), SINKHOLE(0,0,31), SURGE(0,0,31), SLOWZONE(0,0,31),
    SPRINTLOCK(0,0,31), PAUSEGAP(0,0,30), CANCELGAP(0,0,30),
    // Full stone faces. Every finish stays at the height of the final step.
    STEPNEAR(0,1,9), STEPODD(0,1,13), STEPFAR(0,1,27),
    FOURUP(0,4,14), EIGHTUP(0,8,23), DOUBLEDEEP(0,5,23), TRIPLEDEEP(0,5,27), TREADRUN(0,14,43),
    STEPHOOK(8,4,19), STEPDIAG(11,4,21), STEPSPEED(0,5,23), STEPWALK(0,5,23), STEPROOF(0,4,24),
    // Turn into a raised tunnel, or cross a low shelf alongside its wall.
    BENDLEFT(-10,1,8), BENDRIGHT(10,1,10), BENDROOF(-10,1,9), BENDWALK(10,1,11),
    BENDSPEED(-10,1,12), BENDBOOST(10,1,8), BENDSLOW(-10,1,13), BENDFIRST(10,1,1),
    SHELFLEFT(-10,0,9), SHELFRIGHT(10,0,8), SHELFSPEED(-10,0,10), SHELFWALK(10,0,11),
    // Surface of the live-only expedition world. outside.py selects these
    // by geometry. The dry paths themselves never enter the game.
    HILLTOP(348,70,376,419,84,384,70), DOWNHILL(424,86,403,356,71,392,71),
    CONTOUR(363,72,408,411,89,436,72), MEADOW(286,69,386,348,70,372,69),
    RIDGELINE(415,87,307,420,85,368,78), WOODLINE(348,71,359,288,69,363,69),
    GROVE(278,70,337,320,69,298,69), HOLLOW(278,74,264,345,72,281,66),
    RIVERBANK(268,72,288,265,69,358,66), CROSSHILL(344,70,400,396,77,361,70),
    // Sparse landing chains and flat fields with competing routes.
    POSTRUN(0,0,18), LONGPOST(0,0,21), WALLRUN(0,0,18), PANERUN(0,0,18),
    POSTSNAKE(0,0,18), PANEHOOK(4,0,16), POSTMIX(0,0,18), POSTFINISH(0,0,13),
    PRECISION(0,0,22), SKYHOOK(4,0,16), SCISSORS(0,0,18), TIGHTROPE(0,0,20),
    HILLPASS(0,0,35), HILLLEFT(0,0,35), HILLCREST(0,0,35), RIPPLE(0,0,39),
    WEAVE(0,0,39), KNOLLS(0,0,43), WIDELANE(0,0,48), SLALOM(4,0,40),
    // Alternate sides, approach lengths and sight lines. Include a
    // missing strip of floor to catch overly optimistic hill shortcuts.
    EASTBANK(0,0,49), WESTBANK(0,0,46), EARLYBANK(0,0,43), LATEBANK(0,0,47),
    CAUSEWAY(0,0,51), LONGTURN(8,0,45), TREEGAP(-6,0,43), TORNFIELD(0,0,49),
    // A second parkour set combines vertical changes with narrow and
    // off-axis jumps. None of these layouts are supplied to the learner.
    PILLARS(0,3,20), STEPRAIL(0,3,20), GLASSCLIMB(4,3,20), PINWHEEL(2,4,16),
    SKYZIG(0,0,21), ARCHTOPS(0,0,20), SLABHOPS(0,0,20), CROWN(4,2,19),
    CROSSBARS(0,0,22), LEFTWING(-6,0,17), STAGGER(0,0,21), HAIRPIN(5,0,18),
    // Fractional surfaces in a village and a snowy biome.
    DIRTROAD(0,0,26), PAVERS(0,0,28), FARMROW(0,0,27), CARPETS(0,0,25),
    LOFT(0,0,27), FLURRY(0,0,25), DRIFTS(0,0,25), FOOTPATH(0,0,31), CURB(0,1,25),
    // Transfer from a climb to a descent, often across an outside corner.
    SAWRAIL(0,1,20), GLASSDROP(3,0,20), WALLBACK(-3,0,20), SLABRIDGE(0,0,20),
    MIXEDDROP(2,0,20), QUARTERTURN(6,0,16), CRESCENT(-6,0,15), LOOPRAIL(7,0,16),
    HIGHRAIL(1,0,20), HIGHGLASS(-2,0,20),
    NEOLEFT(0,0,8), NEORIGHT(0,0,9), NEODOUBLE(0,0,10), NEEDLE(0,0,2), NEEDLEPAIR(0,0,3),
    CROSSNEO(9,0,0), REVERSED(-9,0,0), NEOSPEED(0,0,9), NEOSLOW(0,0,8),
    NEOSNAKE(0,0,14), BACKTOBACK(0,0,8), RAILNEO(0,0,18),
    // Routes through, over or around terraced ground, including dry stream beds.
    HIGHBANK(0,0,49), WESTSPUR(0,0,46), TWOPEAKS(0,0,51), SADDLE(0,0,48),
    WASH(0,0,47), GULLY(0,0,48), BLUFF(0,0,49), ORCHARD(4,0,47),
    // Controlled currents. The bank and riverbed are solid in both modes.
    RILL(0,-2,23), STONYRUN(2,-2,23), MILLRACE(0,-2,25), WETBOOTS(0,-2,23),
    LEFTFLOW(0,-1,24), RIGHTFLOW(0,-1,24), REEDBED(0,-1,24),
    SLICK(0,0,17), FROSTBITE(0,0,18), ICERISER(0,1,16), ICETURN(4,0,17),
    COLDRAIL(0,0,18), CRYSTAL(0,0,18), FLOE(0,0,22), BLUETOP(0,0,22),
    // One continuous path through the same layouts as the practice world.
    CATWALK(1), SKYLIFT(2), GLISSADE(3), ENCORE(4),
    RIGHTGRADE(0,1,39), LEFTGRADE(0,1,45), TWINRISE(0,2,48), TREELINE(3,3,49),
    HIGHPASS(-2,1,46), DOWNBANK(0,-1,43), DOWNCUT(0,-2,45), LOWPASS(0,-1,44),
    // Vary both the run-up to the beam and the space between successive rises.
    BEAMSHORT(0,5,17), BEAMSPEED(0,6,26), BEAMSLOW(0,5,30), BEAMWALK(0,6,23),
    BEAMLIFT(0,6,22), BEAMRUN(0,5,32), BEAMHIGH(0,5,28), BEAMWIDE(0,6,30),
    // The route descends by one block at each lip, including the short staircase.
    LONELEDGE(0,-1,38), EARLYDROP(0,-1,22), TERRACES(0,-4,51),
    DESCENDERS(0,-4,40), DROPSPEED(0,-3,44), DROPLIFT(0,-3,46),
    DROPCROSS(14,-3,29), DROPTIGHT(0,-4,29), DROPROOF(0,-2,36),
    DROPSTOP(0,-1,17), DROPWALK(0,-2,28), DROPTURN(10,-1,13),
    CLIFFTURN(3,-3,3), SNOWTURN(-6,-2,6), SNOWBEND(-4,0,4), SNOWLIP(0,-2,1),
    OBLIQUE(-3,1,1), MIRRORUP(1,1,3), WIDEUP(3,1,1), OFFSETCHAIN(-6,3,6), OFFSETNEO(-15,3,6),

    // A walkable way around the gap, and isolated landings at nearby offsets.
    RAVINEGAP(1,0,11), RAVINELEFT(-1,0,10), RAVINELIP(1,0,5), RAVINEROCK(1,0,11), RAVINEOFF(1,0,11),
    LEDGE32(2,0,3), LEDGE41(1,0,4), LEDGE33(3,0,3), LEDGE42(2,0,4), LEDGE43(3,0,4),
    NEAR43(-3,0,-4), EDGE43(-3,0,-4), MIRROR43(-3,0,4),
    LIPSTOP(1,0,5), LANDSTOP(1,0,5), LIPSWITCH(1,0,5), BRUSHGAP(1,0,11), SHORTRUN(1,0,5),
    RUNUPONLY(1,0,11), SPEEDGAP(1,0,5), SLOWGAP(1,0,5),
    // Offset the interrupted edge so its temporary failure penalty can't reroute BUCKET4.
    STEPPLACE(0,2,22), STEPSHORT(0,2,16), BUCKET3(0,3,22), BUCKET4(0,4,22), BUCKETSTOP(0,4,28,0,6),
    STACK3(0,3,22), STAIRRUN(0,3,30), STAIRMIRROR(0,3,10,0,40), STAIRBEND(6,3,10), STAIRREST(0,3,20), STAIRSHORT(0,3,15),
    STACK4(0,4,22), STACKTURN(0,4,22), CHOICE4(0,4,22), SCARCE4(0,4,22), BUCKETLIP(0,4,12),
    STEPBUCKET(0,5,38), MIRRORCHAIN(0,5,2,0,40),
    SHORT8(0,3,18), SHORT9(0,3,19), VAULT6(0,2,16), VAULT7(0,2,17),
    VAULT5(0,2,15), SHORTROCK(0,3,18), ROCK9(0,3,19), SHORTBEND(6,3,9), VAULTBEND(6,2,6),
    STONEHOP(0,3,22), CAPSTONE(0,3,22), ROCKSKIP(0,3,22),
    LINKRUN(0,7,39), LINKROCK(0,7,39), LINKHILL(0,8,42), LINKWATER(0,8,48),
    WALLRUB(-2,0,32), BANKRUN(0,0,32), LEDGERUN(0,0,32), GRAZE(4,0,32,-4),
    BANKTURN(4,0,32,-4), EDGETURN(4,0,32,-4), WALLSLIDE(0,0,32),
    SPLICE(0,0,56), RISEFLOW(0,3,56),
    STREAMRISE(0,8,16), STREAMY(0,8,12), STREAMLIP(0,8,22),
    FLOWSTEP(0,8,16), FLOWHOP(0,0,26), FLOWSKIP(0,0,26),
    WILDVAULT(282,68,315,270,70,315,66),
    DROP1(0,-1,48), DROP2(0,-2,48), DROP3(0,-3,48), DROPCHAIN(0,-4,52),
    VINEGRAZE(4,0,32,-4), VINEBRUSH(0,0,32),
    TIGHTL(12,0,16), TIGHTVINE(12,0,16), TIGHTHEAD(12,0,16), TIGHTFOOT(12,0,16),
    TIGHTSTEP(-12,1,16), TIGHTDIAG(7,0,29,-7), TIGHTPILLARS(0,0,36),
    PURPLELOW(10,0,6), PURPLEHIGH(10,0,6), PURPLERISE(10,1,6),
    STUMP(0,3,20), STUMP4(0,3,20), SHELFRUN(0,3,20), TERRACE(0,3,20), HILLSIDE(0,3,20),
    GAPCARRY(0,0,50), GAPUP(0,1,29), GAPBRAKE(0,0,13), BRUSHARC(0,0,32), BRUSHBACK(0,0,32),
    BUCKETDROP(0,-5,23), BUCKETDRIFT(0,-5,23);

    boolean bucketLanding() {
        return this == BUCKETDROP || this == BUCKETDRIFT;
    }

    boolean momentumTrial() {
        return this == GAPCARRY || this == GAPUP || this == GAPBRAKE || this == BRUSHARC || this == BRUSHBACK
                || bucketLanding();
    }

    double startOffset() {
        return switch (this) {
            case NEAR43 -> .38447;
            case EDGE43 -> .22397;
            case WALLRUB, WALLSLIDE, GRAZE, BANKTURN, EDGETURN, VINEGRAZE, VINEBRUSH -> .301;
            case BANKRUN -> .24;
            case LEDGERUN -> .06;
            default -> .5;
        };
    }

    double startOffsetZ() {
        return switch (this) {
            case NEAR43 -> .28346;
            case EDGE43 -> .10096;
            default -> .5;
        };
    }

    static final BlockPos START = origin(0, 0, 0);
    final BlockPos start, goal;
    final int bottom;
    final boolean natural;
    final String id;
    private final String kit;
    final boolean allowSprint;

    Course() {
        // Loaded only by the optional, loopback-only test recorder.
        String[] fields = System.getProperty("soprano.lab.revisit","revisit,0,0,0,0,0,0,0,NORMAL,true").split(",");
        if (fields.length!=10 || !fields[0].matches("[a-z]+[0-9]*")) throw new IllegalArgumentException("Bad lane");
        id = fields[0];
        natural = true;
        start = new BlockPos(Integer.parseInt(fields[1]),Integer.parseInt(fields[2]),Integer.parseInt(fields[3]));
        goal = new BlockPos(Integer.parseInt(fields[4]),Integer.parseInt(fields[5]),Integer.parseInt(fields[6]));
        bottom = Integer.parseInt(fields[7]);
        kit = fields[8];
        allowSprint = Boolean.parseBoolean(fields[9]);
    }

    Course(int lane) {
        this(0,0,56,Boolean.getBoolean("soprano.lab.practice") ? lane*16-40 : 0);
    }

    Course(int x, int y, int z) {
        this(x,y,z,0);
    }

    Course(int x, int y, int z, int shift) {
        this(x,y,z,shift,0);
    }

    Course(int x, int y, int z, int shift, int startZ) {
        natural = false;
        start = origin(shift, 0, startZ);
        goal = origin(shift+x, y, z);
        bottom = start.getY();
        id = name().toLowerCase(Locale.ROOT);
        kit = "";
        allowSprint = !id.equals("nosprint") && !id.equals("stepwalk") && !id.equals("bendwalk")
                && !id.equals("shelfwalk") && !id.equals("beamwalk") && !id.equals("dropwalk");
    }

    Course(int x, int y, int z, int gx, int gy, int gz, int low) {
        natural = true;
        start = new BlockPos(x,y,z);
        goal = new BlockPos(gx,gy,gz);
        bottom = low;
        id = name().toLowerCase(Locale.ROOT);
        kit = "";
        allowSprint = true;
    }

    private static BlockPos origin(int x, int y, int z) {
        return new BlockPos(312 + x, 280 + y, 306 + z);
    }

    double standingY() {
        return goal.getY() + (this == POSTFINISH ? 0.5 : this == SLAB ? -0.5 : 0);
    }

    boolean modifier() {
        return ordinal() >= SPEED.ordinal() && ordinal() <= DEPTH.ordinal();
    }

    boolean standard() {
        return !momentumTrial() && !fieldTrial() && this != SPLICE && this != RISEFLOW && !contact() && !interaction() && !ravine() && !corners() && !unseen() && !riser() && this != REVISIT && !changing() && this != ENDURANCE
                && !task() && !expedition() && !runway() && !landing() && !iceTurn() && !sprintDrop() && !vines() && !tight()
                && !ascent() && !elbow() && !beam() && !downhillRun() && !outside() && !parkour() && !detour() && !grade() && !village() && !stream();
    }

    boolean fieldTrial() {
        return this==FLOWSKIP || waterfall() || stoneTrial();
    }

    boolean waterfall() {
        return this==STREAMRISE || this==STREAMY || this==STREAMLIP || this==FLOWSTEP;
    }

    boolean stoneTrial() {
        return this==FLOWSTEP || this==FLOWHOP || this==WILDVAULT;
    }

    BlockPos streamSource() {
        return START.offset(0,this==STREAMRISE ? 7 : 8,this==STREAMLIP ? 12 : 11);
    }

    boolean contact() {
        return ordinal()>=WALLRUB.ordinal() && ordinal()<=WALLSLIDE.ordinal();
    }

    boolean sprintDrop() {
        return this == DROP1 || this == DROP2 || this == DROP3 || this == DROPCHAIN;
    }

    // Depth under the player's centre, independent of when their feet leave the lip.
    int dropDepth(int z) {
        if (this == DROPCHAIN) return z < 12 ? 0 : z < 25 ? 1 : z < 38 ? 3 : 4;
        return z < 22 ? 0 : start.getY() - goal.getY();
    }

    boolean vines() {
        return this == VINEGRAZE || this == VINEBRUSH || this == TIGHTVINE;
    }

    boolean tight() {
        return ordinal() >= TIGHTL.ordinal() && ordinal() <= PURPLERISE.ordinal();
    }

    private int vineStart() {
        return this == TIGHTVINE ? 16 : 7;
    }

    private int vineEnd() {
        return this == TIGHTVINE ? 16 : this == VINEGRAZE ? 10 : 18;
    }

    boolean vinesIntact(ClientLevel level) {
        for (int y = 0; y <= 2; y++) {
            if (this == VINEGRAZE) {
                var front = level.getBlockState(START.offset(-1,y,6));
                if (!front.is(Blocks.VINE) || !front.getValue(VineBlock.SOUTH)) return false;
            }
            for (int z = vineStart(); z <= vineEnd(); z++) {
                var side = level.getBlockState(START.offset(0,y,z));
                if (!side.is(Blocks.VINE) || !side.getValue(VineBlock.WEST)) return false;
            }
        }
        return true;
    }

    boolean landing() {
        return this == SLIMEGAPS || this == GLACIER || this == GLACIERWIDE;
    }

    boolean iceTurn() {
        return ordinal() >= TURNLEFT.ordinal() && ordinal() <= TURNLOW.ordinal();
    }

    boolean runway() {
        return ordinal() >= LONGSTONE.ordinal() && ordinal() <= ICEEDGE.ordinal();
    }

    boolean task() {
        return this == MINE || this == BRIDGE || this == LADDER;
    }

    boolean interaction() {
        return ordinal() >= STEPPLACE.ordinal() && ordinal() <= MIRRORCHAIN.ordinal() || freerun() || shelves() || links();
    }

    boolean links() {
        return ordinal() >= LINKRUN.ordinal() && ordinal() <= LINKWATER.ordinal();
    }

    boolean freerun() {
        return ordinal() >= SHORT8.ordinal() && ordinal() <= ROCKSKIP.ordinal();
    }

    boolean shelves() {
        return ordinal() >= STUMP.ordinal() && ordinal() <= HILLSIDE.ordinal();
    }

    int shelfHeight(int gap) {
        return switch (this) {
            case STUMP -> gap == 3 ? 2 : 0;
            case STUMP4 -> gap == 4 ? 2 : 0;
            case SHELFRUN -> gap <= 4 ? 1 : 0;
            case TERRACE, HILLSIDE -> gap > 6 ? 0 : this == HILLSIDE && gap <= 3 ? 2 : 1;
            default -> 0;
        };
    }

    boolean stoneStep() {
        return this == STONEHOP || this == ROCKSKIP || this == SHORTROCK || this == ROCK9;
    }

    boolean stoneBase() {
        return this == CAPSTONE || this == ROCKSKIP || this == SHORTROCK || this == ROCK9;
    }

    boolean needsStep() {
        return stepOnly() || this == STEPBUCKET || this == MIRRORCHAIN;
    }

    boolean stepOnly() {
        return this == STEPPLACE || this == STEPSHORT;
    }

    boolean runningStairs() {
        return freerun() || shelves() || this == STACK3 || this == STAIRRUN || this == STAIRMIRROR || this == STAIRBEND || this == STAIRREST;
    }

    int stackSize() {
        return this == STAIRSHORT ? 2 : this == STACK4 || this == STACKTURN || this == CHOICE4 || this == SCARCE4 ? 3 : 0;
    }

    int startingBlocks() {
        if (links()) return this == LINKWATER ? 6 : 32;
        if (this == SCARCE4 || this == STEPBUCKET || this == MIRRORCHAIN) return 6;
        return needsStep() || runningStairs() || stackSize()>0 ? 32 : 0;
    }

    boolean hasBucket() {
        if (links()) return this == LINKWATER;
        return !stepOnly() && !runningStairs() && this != STAIRSHORT && this != STACK4 && this != STACKTURN;
    }

    int firstWall() {
        if (this == SHORTBEND || this == VAULTBEND) return goal.getZ()-start.getZ()-1;
        if (freerun() || shelves()) return goal.getZ()-start.getZ()-10;
        if (this == STAIRRUN || this == STAIRMIRROR) return 20;
        if (this == STAIRBEND || this == STAIRREST) return 10;
        if (this == STAIRSHORT) return 5;
        return this == STEPSHORT ? 6 : 12;
    }

    int forward() {
        return this == MIRRORCHAIN || this == STAIRMIRROR ? -1 : 1;
    }

    boolean taskComplete(ClientLevel level) {
        if (this == MINE) {
            return level.getBlockState(START.offset(0,0,14)).isAir()
                    && level.getBlockState(START.offset(0,1,14)).isAir();
        }
        if (this == BRIDGE) {
            for (int z = 12; z <= 16; z++) {
                boolean supported = false;
                for (int x = -3; x <= 3; x++) {
                    if (level.getBlockState(START.offset(x,-1,z)).is(Blocks.DIRT)) supported = true;
                }
                if (!supported) return false;
            }
        }
        return true;
    }

    boolean changing() {
        return ordinal() >= BARRIER.ordinal() && ordinal() <= CANCELGAP.ordinal();
    }

    boolean parkour() {
        return ordinal()>=POSTRUN.ordinal() && ordinal()<=TIGHTROPE.ordinal() || skyline() || switches() || neo() || iceJump() || circuit();
    }

    boolean corners() {
        return ordinal()>=CLIFFTURN.ordinal() && ordinal()<=OFFSETNEO.ordinal();
    }

    boolean ravine() {
        return ordinal()>=RAVINEGAP.ordinal() && ordinal()<=SLOWGAP.ordinal();
    }

    boolean runwayTest() {
        return ordinal()>=LIPSTOP.ordinal() && ordinal()<=SLOWGAP.ordinal();
    }

    boolean oblique() {
        return ordinal()>=OBLIQUE.ordinal() && ordinal()<=OFFSETNEO.ordinal();
    }

    boolean circuit() {
        return ordinal()>=CATWALK.ordinal() && ordinal()<=ENCORE.ordinal();
    }

    boolean iceJump() {
        return ordinal()>=SLICK.ordinal() && ordinal()<=BLUETOP.ordinal();
    }

    boolean neo() {
        return ordinal()>=NEOLEFT.ordinal() && ordinal()<=RAILNEO.ordinal();
    }

    boolean skyline() {
        return ordinal()>=PILLARS.ordinal() && ordinal()<=HAIRPIN.ordinal();
    }

    boolean village() {
        return ordinal()>=DIRTROAD.ordinal() && ordinal()<=CURB.ordinal();
    }

    boolean switches() {
        return ordinal()>=SAWRAIL.ordinal() && ordinal()<=HIGHGLASS.ordinal();
    }

    private boolean boostedPosts() {
        return this==HIGHRAIL || this==HIGHGLASS;
    }

    boolean soilIntact(ClientLevel level) {
        if (this!=FARMROW) return true;
        for (int x=-3;x<=3;x++) {
            for (int z=4;z<=21;z++) {
                if (!level.getBlockState(START.offset(x,-1,z)).is(Blocks.FARMLAND)) return false;
            }
        }
        return true;
    }

    boolean detour() {
        return ordinal()>=HILLPASS.ordinal() && ordinal()<=TORNFIELD.ordinal() || foothill();
    }

    boolean foothill() {
        return ordinal()>=HIGHBANK.ordinal() && ordinal()<=ORCHARD.ordinal();
    }

    boolean downhillRun() {
        return ordinal()>=LONELEDGE.ordinal() && ordinal()<=DROPTURN.ordinal();
    }

    boolean beam() {
        return ordinal()>=BEAMSHORT.ordinal() && ordinal()<=BEAMWIDE.ordinal();
    }

    private boolean lowBoost() {
        return this==BEAMLIFT || this==BEAMRUN || this==BEAMWIDE;
    }

    boolean grade() {
        return ordinal()>=RIGHTGRADE.ordinal() && ordinal()<=LOWPASS.ordinal();
    }

    boolean stream() {
        return ordinal()>=RILL.ordinal() && ordinal()<=REEDBED.ordinal();
    }

    private boolean across() {
        return this==LEFTFLOW || this==RIGHTFLOW || this==REEDBED;
    }

    private boolean waterBoots() {
        return this==DEPTH || this==WETBOOTS || this==REEDBED;
    }

    int lowestFloor() {
        if (stream() || downhillRun() || sprintDrop() || bucketLanding() || corners() && !oblique()) return goal.getY();
        if (grade()) return this==LOWPASS ? bottom-2 : Math.min(bottom,goal.getY());
        // The dry stream beds have walkable surfaces below the start.
        return this==WASH || this==GULLY ? bottom-2 : bottom;
    }

    boolean flank() {
        return ordinal()>=EASTBANK.ordinal() && ordinal()<=TORNFIELD.ordinal();
    }

    boolean ascent() {
        return ordinal() >= STEPNEAR.ordinal() && ordinal() <= STEPROOF.ordinal();
    }

    boolean elbow() {
        return ordinal()>=BENDLEFT.ordinal() && ordinal()<=SHELFWALK.ordinal();
    }

    boolean outside() {
        return ordinal() >= HILLTOP.ordinal() && ordinal() <= CROSSHILL.ordinal();
    }

    boolean gapControl() {
        return this == PAUSEGAP || this == CANCELGAP;
    }

    boolean unseen() {
        return ordinal() >= RIFT.ordinal() && ordinal() <= ARCH.ordinal();
    }

    boolean expedition() {
        return ordinal() >= OUTCROP.ordinal() && ordinal() <= NARROWS.ordinal();
    }

    boolean riser() {
        return this == STAIRTURN || this == STAIRSUMMIT;
    }

    void change(Path console) throws IOException {
        Layout l = new Layout();
        switch (this) {
            case BARRIER -> l.fill(-1,0,16,1,3,18,Blocks.STONE);
            case SINKHOLE -> l.fill(-1,-1,16,1,-1,19,Blocks.AIR);
            case SURGE -> l.commands.append("effect give Dev minecraft:speed 30 1 true\n");
            case SLOWZONE -> l.commands.append("effect give Dev minecraft:slowness 30 2 true\n");
            default -> throw new IllegalArgumentException(id);
        }
        Files.writeString(console,l.commands,StandardOpenOption.APPEND);
    }

    boolean changed(ClientLevel level, LocalPlayer player) {
        return switch (this) {
            case BARRIER -> level.getBlockState(START.offset(0,0,16)).is(Blocks.STONE);
            case SINKHOLE -> level.getBlockState(START.offset(0,-1,16)).isAir();
            case SURGE -> player.hasEffect(MobEffects.SPEED) && player.getAttributeValue(Attributes.MOVEMENT_SPEED)>0.135;
            case SLOWZONE -> player.hasEffect(MobEffects.SLOWNESS) && player.getAttributeValue(Attributes.MOVEMENT_SPEED)<0.08;
            default -> throw new IllegalArgumentException(id);
        };
    }

    Layout prepare(Path console, boolean enabled) throws IOException {
        Layout l = new Layout();
        if (circuit() && Boolean.getBoolean("soprano.lab.practice")) {
            // Validate the blocks already present in the zip. Send only
            // the menu command, never the generated fill commands.
            l.circuitMap(console.getParent().getParent().resolve("circuits.txt"));
            int lane=ordinal()-CATWALK.ordinal()+1;
            Files.writeString(console,"execute as Dev at @s run trigger race set "+lane+"\n",StandardOpenOption.APPEND);
            return l;
        }
        l.commands.append("effect clear Dev\n");
        if (natural) {
            // Surface routes acknowledge setup on the existing staging pad.
            // No server commands change the natural ground or vegetation.
            int yaw = (int)Math.round(Math.toDegrees(Math.atan2(start.getX()-goal.getX(), goal.getZ()-start.getZ())));
            l.commands.append("clear Dev\neffect give Dev minecraft:instant_health 1 5 true\n")
                    .append("effect give Dev minecraft:night_vision 120 0 true\n");
            if (stoneTrial()) l.commands.append("gamemode survival Dev\nitem replace entity Dev hotbar.0 with minecraft:cobblestone 32\n");
            switch (kit) {
                case "SPEED_II" -> l.commands.append("effect give Dev minecraft:speed 120 1 true\n");
                case "JUMP_II" -> l.commands.append("effect give Dev minecraft:jump_boost 120 1 true\n");
                case "SLOWNESS" -> l.commands.append("effect give Dev minecraft:slowness 120 0 true\n");
                case "", "NORMAL", "HUNGRY" -> { }
                default -> throw new IllegalArgumentException(kit);
            }
            l.commands.append("tp Dev ").append(start.getX()+0.5).append(' ').append(start.getY()).append(' ')
                    .append(start.getZ()+0.5).append(' ').append(yaw).append(" 10\n");
            Block marker = enabled ? Blocks.EMERALD_BLOCK : Blocks.GOLD_BLOCK;
            boolean waitForChunk = riser() || this==REVISIT || expedition() || this==WILDVAULT;
            if (!waitForChunk) {
                int z = outside() ? 0 : -3;
                l.fill(-4,-1,z,-4,-1,z,marker);
            }
            Files.writeString(console, l.commands, StandardOpenOption.APPEND);
            if (waitForChunk) {
                // This cave is outside the preloaded area. The teleport
                // requests the chunk, but a same-tick fill can still fail.
                int x = start.getX()-START.getX(), z = start.getZ()-START.getZ();
                l.commands.setLength(0);
                l.fill(x,-1,z,x,-1,z,marker);
                l.afterLoad = console;
            }
            return l;
        }
        // Clear the union of all arena footprints, even for narrow courses.
        // A leftover ice bend to the west is a walkable bypass of the bridge.
        // Split the clear to stay under the vanilla fill limit. Catch falls
        // well below the walking surface.
        l.commands.append("fill 294 274 302 312 289 369 minecraft:air\n")
                .append("fill 313 274 302 330 289 369 minecraft:air\n")
                .append("fill 310 290 313 314 297 352 minecraft:air\n")
                .append("fill 294 274 302 330 274 369 minecraft:stone\n");
        if (interaction()) {
            // Build the walls after clearing Dev's inventory, alongside the kit.
        } else if (ravine()) {
            l.ravineMap();
        } else if (corners()) {
            l.cornerMap();
        } else if (tight()) {
            l.tightMap();
        } else if (circuit()) {
            l.circuitMap(console.getParent().getParent().resolve("circuits.txt"));
        } else if (parkour()) {
            l.parkourMap();
        } else if (grade()) {
            l.fill(-18,-1,-3,18,-1,53,Blocks.CONCRETE.green());
            l.gradeMap();
        } else if (detour()) {
            // Extend the controlled platform beyond the 15-block corridor.
            l.fill(-18,-1,-3,18,-1,53,Blocks.CONCRETE.green());
            switch (this) {
                case HILLPASS -> l.fill(-4,0,8,0,0,18,Blocks.MOSS_BLOCK);
                case HILLLEFT -> l.fill(0,0,8,4,0,18,Blocks.MOSS_BLOCK);
                case HILLCREST -> l.fill(-7,0,10,7,0,17,Blocks.MOSS_BLOCK);
                case RIPPLE -> {
                    for (int j=6;j<34;j+=6) l.fill(-4,0,j,3,0,j+2,Blocks.MOSS_BLOCK);
                }
                case WEAVE -> {
                    for (int j=6;j<34;j+=6) {
                        int x=j%12==0 ? 0 : -2;
                        l.fill(x,0,j,x+2,0,j+2,Blocks.MOSS_BLOCK);
                    }
                }
                case KNOLLS -> {
                    for (int j=4;j<38;j+=4) l.fill(-9,0,j,7,0,j+1,Blocks.MOSS_BLOCK);
                }
                case WIDELANE -> {
                    for (int j=5;j<43;j+=4) l.fill(-14,0,j,11,0,j+1,Blocks.MOSS_BLOCK);
                }
                case SLALOM -> {
                    for (int j=5;j<37;j+=6) {
                        int x=j%12==5 ? -3 : 2;
                        l.fill(x,0,j,x+5,0,j+1,Blocks.MOSS_BLOCK);
                    }
                }
                case EASTBANK -> l.fill(-10,0,20,4,0,24,Blocks.MOSS_BLOCK);
                case WESTBANK -> l.fill(-3,0,17,9,0,27,Blocks.MOSS_BLOCK);
                case EARLYBANK -> l.fill(-9,0,4,3,0,12,Blocks.MOSS_BLOCK);
                case LATEBANK -> l.fill(-4,0,30,10,0,41,Blocks.MOSS_BLOCK);
                case CAUSEWAY -> {
                    l.fill(-8,0,14,3,0,23,Blocks.MOSS_BLOCK);
                    l.fill(-11,0,26,5,0,33,Blocks.MOSS_BLOCK);
                }
                case LONGTURN -> {
                    l.fill(-5,0,15,9,0,19,Blocks.MOSS_BLOCK);
                    l.fill(-5,0,20,11,0,23,Blocks.MOSS_BLOCK);
                    l.fill(-5,0,24,7,0,26,Blocks.MOSS_BLOCK);
                }
                case TREEGAP -> {
                    for (int z=9;z<=36;z+=9) {
                        int x=z%2==0 ? -5 : -2;
                        l.fill(x,0,z,x,3,z,Blocks.OAK_LOG);
                        l.fill(x-2,2,z-2,x+2,4,z+2,Blocks.OAK_LEAVES);
                    }
                    l.fill(-5,0,12,1,0,15,Blocks.MOSS_BLOCK);
                }
                case TORNFIELD -> {
                    l.fill(-8,0,15,3,0,31,Blocks.MOSS_BLOCK);
                    l.fill(4,-1,19,7,-1,24,Blocks.AIR);
                }
                case HIGHBANK -> l.terrace(-10,14,3,30,3);
                case WESTSPUR -> l.terrace(-3,10,12,25,2);
                case TWOPEAKS -> {
                    l.terrace(-12,9,4,20,3);
                    l.terrace(-10,27,6,35,2);
                }
                case SADDLE -> {
                    l.terrace(-15,13,15,30,1);
                    l.terrace(-15,13,3,30,3);
                    l.terrace(5,13,15,30,3);
                }
                case WASH -> l.channel(-5,14,10,28);
                case GULLY -> {
                    l.channel(-15,12,15,20);
                    l.terrace(-7,29,6,39,3);
                }
                case BLUFF -> {
                    l.terrace(-12,14,2,31,3);
                    // The nearest flat line on the right runs over a hole.
                    l.fill(3,-1,17,6,-1,28,Blocks.AIR);
                }
                case ORCHARD -> {
                    l.terrace(-4,12,6,24,2);
                    l.terrace(2,32,10,39,2);
                    for (int x : new int[]{-6,8}) {
                        l.fill(x,0,18,x,3,18,Blocks.OAK_LOG);
                        l.fill(x-2,2,16,x+2,4,20,Blocks.OAK_LEAVES);
                    }
                }
                default -> throw new IllegalStateException(id);
            }
        } else if (sprintDrop()) {
            // Solid, nine-wide landings. Keep each edge well away from goal braking.
            int from = -3;
            for (int z = from; z <= 58; z++) {
                if (z == 58 || dropDepth(z) != dropDepth(z + 1)) {
                    l.fill(-4,-1-dropDepth(z),from,4,-1-dropDepth(z),z,Blocks.STONE);
                    from = z + 1;
                }
            }
        } else if (downhillRun()) {
            l.downhillMap();
        } else if (beam()) {
            switch (this) {
                case BEAMSHORT -> l.rises(2,2);
                case BEAMSPEED -> l.rises(8,2);
                case BEAMSLOW -> l.rises(5,4);
                case BEAMWALK -> l.rises(4,2);
                case BEAMLIFT -> l.rises(5,2);
                case BEAMRUN -> l.rises(12,3);
                case BEAMHIGH -> l.rises(8,3);
                case BEAMWIDE -> l.rises(2,4);
                default -> throw new AssertionError(this);
            }
        } else if (elbow()) {
            l.elbowMap();
        } else if (ascent()) {
            switch (this) {
                case STEPNEAR -> l.rises(1, 1);
                case STEPODD -> l.rises(5, 1);
                case STEPFAR -> l.rises(19, 1);
                case FOURUP -> l.rises(3, 1);
                case EIGHTUP -> l.rises(8, 1);
                case DOUBLEDEEP, TREADRUN, STEPSPEED, STEPWALK -> l.rises(7, 2);
                case TRIPLEDEEP, STEPROOF -> l.rises(7, 3);
                case STEPHOOK -> {
                    // Climb south, turn east just past the second rise, then south again.
                    l.fill(-1,-1,-3,1,-1,5,Blocks.STONE);
                    l.fill(-1,-1,6,1,0,7,Blocks.STONE);
                    l.fill(-1,-1,8,6,1,10,Blocks.STONE);
                    l.fill(7,-1,8,9,2,11,Blocks.STONE);
                    l.fill(7,-1,12,9,3,22,Blocks.STONE);
                }
                case STEPDIAG -> {
                    // Three cells per row, two overlapping. Each rise also has
                    // an ordinary cardinal approach with diagonal ascent off.
                    for (int z = -3; z <= 24; z++) {
                        int x = Math.clamp(z - 3, 0, 11);
                        int height = Math.clamp((z - 2) / 3, 0, 4);
                        l.fill(x-1,-1,z,x+1,height-1,z,Blocks.STONE);
                    }
                }
                default -> throw new IllegalStateException(id);
            }
        } else if (this == SLIMEGAPS) {
            // Lane 2393. First jump lands on slime just before a second gap.
            l.fill(-2,-1,-3,2,-1,6,Blocks.STONE);
            l.fill(-2,-1,9,2,-1,11,Blocks.SLIME_BLOCK);
            l.fill(-2,-1,12,2,-1,15,Blocks.STONE);
            l.fill(-2,-1,17,2,-1,19,Blocks.SLIME_BLOCK);
            l.fill(-2,-1,20,2,-1,26,Blocks.STONE);
        } else if (this == GLACIER || this == GLACIERWIDE || iceTurn()) {
            // Lanes 4727/8823 and 5623. The turn extends beyond the west
            // side of the standard arena. The last icy cell is the goal.
            boolean wide = this == GLACIERWIDE;
            int half = wide ? 2 : 1;
            int outer = this == TURNRIGHT || this == TURNPACK || this == TURNBOOST ? 7 : -7;
            int west = Math.min(0,outer)-half, east = Math.max(0,outer)+half;
            int finish = goal.getZ()-start.getZ();
            Block ice = this == TURNPACK ? Blocks.PACKED_ICE : Blocks.BLUE_ICE;
            l.fill(-half,-1,-3,half,-1,4,Blocks.STONE);
            l.fill(west,-1,5,east,-1,wide ? 9 : 7,Blocks.STONE);
            l.fill(outer-half,-1,wide ? 10 : 8,outer+half,-1,13,Blocks.STONE);
            if (wide) l.fill(west,-1,13,half,-1,13,Blocks.STONE);
            l.fill(west,-1,14,east,-1,15+half,ice);
            l.fill(-half,-1,16+half,half,-1,finish,ice);
            if (this == TURNLOW) l.fill(-half,2,18,half,2,finish,Blocks.STONE);
        } else if (this==FLOWHOP || this==FLOWSKIP) {
            l.commands.append("gamemode survival Dev\n");
            l.fill(-12,-1,-3,12,-1,35,Blocks.STONE);
            int distance=this==FLOWHOP ? 5 : 7;
            l.fill(distance,0,12,distance,0,12,Blocks.WATER);
        } else if (waterfall()) {
            l.commands.append("gamemode survival Dev\n");
            l.fill(-15,-1,-3,15,-1,43,Blocks.STONE);
            l.fill(-15,0,12,15,7,43,Blocks.STONE);
            for (int i=0;i<7;i++) l.fill(11,0,5+i,13,i,5+i,Blocks.STONE);
            var source=streamSource();
            l.commands.append("setblock 312 ").append(source.getY()).append(' ').append(source.getZ())
                    .append(" minecraft:water\n");
        } else if (bucketLanding()) {
            // The arena's stone catch floor is five blocks below takeoff.
            l.fill(-3,-1,-3,3,-1,10,Blocks.STONE);
        } else if (this == GAPCARRY) {
            l.fill(-2,-1,-3,2,-1,55,Blocks.STONE);
            l.fill(-2,-1,9,2,-1,10,Blocks.AIR);
            l.fill(-2,-1,21,2,-1,23,Blocks.AIR);
            l.fill(-2,-1,38,2,-1,38,Blocks.AIR);
        } else if (this == GAPUP || this == GAPBRAKE) {
            l.fill(-2,-1,-3,2,-1,10,Blocks.STONE);
            if (this==GAPUP) l.fill(-2,-1,13,2,0,34,Blocks.STONE);
            else l.fill(0,-1,13,0,-1,13,Blocks.STONE);
        } else if (this == BRUSHARC || this == BRUSHBACK) {
            l.fill(-5,-1,-3,5,-1,35,Blocks.STONE);
            int sign=this==BRUSHARC ? 1:-1;
            for (int z : new int[]{8,16,24}) {
                l.fill(Math.min(0,sign*5),0,z,Math.max(0,sign*5),3,z+1,Blocks.STONE);
                sign=-sign;
            }
        } else if (this == SPLICE || this == RISEFLOW) {
            l.fill(-3,-1,-3,3,-1,61,Blocks.STONE);
            if (this == RISEFLOW) {
                for (int h=0; h<3; h++) l.fill(-3,h,12+16*h,3,h,61,Blocks.STONE);
            }
        } else if (this == ENDURANCE) {
            // Four 3-wide lanes, linked at alternating ends. One goal requires
            // repeated route-window changes and three tight turns. Parkour is off.
            for (int x = 0; x <= 12; x += 4) {
                l.fill(x-1, -1, -1, x+1, -1, 58, Blocks.STONE);
            }
            l.fill(2, -1, 56, 2, -1, 58, Blocks.STONE);
            l.fill(6, -1, -1, 6, -1, 1, Blocks.STONE);
            l.fill(10, -1, 56, 10, -1, 58, Blocks.STONE);
            l.fill(-1, -1, 20, 1, -1, 30, Blocks.PACKED_ICE);
            l.fill(3, 2, 35, 5, 2, 48, Blocks.STONE);
            l.fill(3, -1, 17, 5, -1, 24, Blocks.STONE_SLAB);
            l.fill(7, 0, 10, 9, 0, 16, Blocks.STONE);
            l.fill(11, -1, 28, 13, -1, 43, Blocks.BLUE_ICE);
        } else if (this == ICEBEND) {
            l.fill(-1,-1,-3,1,-1,25,Blocks.PACKED_ICE);
            l.fill(2,-1,23,8,-1,25,Blocks.BLUE_ICE);
            l.fill(9,-1,23,11,-1,45,Blocks.STONE);
        } else if (runway()) {
            Block ground = switch (this) {
                case LONGPACK, MELTING -> Blocks.PACKED_ICE;
                case LONGFROST -> Blocks.ICE;
                case LONGSTONE, LONGFLOAT, FREEZING -> Blocks.STONE;
                default -> Blocks.BLUE_ICE;
            };
            l.fill(-3,-1,-3,3,-1,this == ICEEDGE ? 42 : 62,ground);
            if (this == FREEZING) l.fill(-3,-1,20,3,-1,62,Blocks.BLUE_ICE);
            if (this == MELTING) l.fill(-3,-1,28,3,-1,62,Blocks.STONE);
            if (this == BLUEROOF) l.fill(-3,2,-3,3,2,62,Blocks.STONE);
        } else if (stream()) {
            // Construct after clearing equipment so the boots are retained.
        } else if (this == BEND) {
            l.fill(-1, -1, -3, 1, -1, 10, Blocks.STONE);
            l.fill(0, -1, 8, 9, -1, 10, Blocks.STONE);
            l.fill(8, -1, 8, 10, -1, 23, Blocks.STONE);
        } else {
            l.fill(-3, -1, -3, 3, -1, this == EDGE ? 18 : this == CHAIN ? 62 : 35, Blocks.STONE);
        }
        l.commands.append("clear Dev\n").append("effect give Dev minecraft:instant_health 1 5 true\n")
                .append("effect give Dev minecraft:night_vision 120 0 true\n");
        if (stoneTrial()) l.commands.append("gamemode survival Dev\nitem replace entity Dev hotbar.0 with minecraft:cobblestone 32\n");
        switch (this) {
            case STEPPLACE, STEPSHORT, BUCKET3, BUCKET4, BUCKETSTOP, BUCKETLIP, STACK3, STACK4, STACKTURN, CHOICE4, SCARCE4,
                    STAIRRUN, STAIRMIRROR, STAIRBEND, STAIRREST, STAIRSHORT, STEPBUCKET, MIRRORCHAIN,
                    SHORT8, SHORT9, VAULT5, VAULT6, VAULT7, SHORTROCK, ROCK9, SHORTBEND, VAULTBEND,
                    STONEHOP, CAPSTONE, ROCKSKIP, LINKRUN, LINKROCK, LINKHILL, LINKWATER,
                    STUMP, STUMP4, SHELFRUN, TERRACE, HILLSIDE -> l.interactionMap();
            case RILL, STONYRUN, MILLRACE, WETBOOTS, LEFTFLOW, RIGHTFLOW, REEDBED -> l.current();
            case MINE -> {
                l.fill(-3,0,14,3,4,14,Blocks.BEDROCK);
                l.fill(0,0,14,0,1,14,Blocks.STONE);
                l.commands.append("item replace entity Dev hotbar.0 with minecraft:diamond_pickaxe\n");
            }
            case BRIDGE -> {
                l.fill(-3,-1,12,3,-1,16,Blocks.AIR);
                l.commands.append("item replace entity Dev hotbar.0 with minecraft:dirt 16\n");
            }
            case BUCKETDROP, BUCKETDRIFT -> l.commands.append("gamemode survival Dev\nitem replace entity Dev hotbar.0 with minecraft:water_bucket\n");
            case LADDER -> {
                l.fill(-3,0,14,3,3,35,Blocks.STONE);
                l.fill(0,0,13,0,3,13,Blocks.LADDER);
            }
            case CAVE -> {
                l.fill(-3, 0, 1, -3, 3, 28, Blocks.STONE);
                l.fill(3, 0, 1, 3, 3, 28, Blocks.STONE);
                l.fill(-2, 3, 1, 2, 3, 28, Blocks.STONE);
                l.fill(-2, 2, 3, 2, 2, 7, Blocks.STONE);
                l.fill(-2, 0, 8, 0, 2, 9, Blocks.STONE);
                l.fill(0, 0, 15, 2, 2, 16, Blocks.STONE);
                l.fill(-2, 2, 18, 2, 2, 22, Blocks.STONE);
            }
            case STEPS, BOOST, FLOAT -> {
                l.fill(-3, 0, 6, 3, 0, 13, Blocks.STONE);
                if (this == BOOST) l.commands.append("effect give Dev minecraft:jump_boost 120 1 true\n");
                if (this == FLOAT) l.commands.append("effect give Dev minecraft:slow_falling 120 0 true\n");
            }
            case SPEED, BLUEBOOST, TURNSPEED, STEPSPEED, BENDSPEED, SHELFSPEED, BEAMSPEED, DROPSPEED, SPEEDGAP -> l.commands.append("effect give Dev minecraft:speed 120 1 true\n");
            case BEAMLIFT, BEAMRUN, BEAMWIDE -> l.commands.append("effect give Dev minecraft:jump_boost 120 0 true\n");
            case SLIMEGAPS, TURNBOOST, BENDBOOST, BEAMHIGH, DROPLIFT -> l.commands.append("effect give Dev minecraft:jump_boost 120 1 true\n");
            case LONGFLOAT, BLUEFLOAT -> l.commands.append("effect give Dev minecraft:slow_falling 120 0 true\n");
            case SLOWNESS, BENDSLOW, BEAMSLOW, SLOWGAP -> l.commands.append("effect give Dev minecraft:slowness 120 0 true\n");
            case SOULSAND -> l.fill(-3, -1, 4, 3, -1, 19, Blocks.SOUL_SAND);
            // The route planner excludes honey as support. Give it a dry bypass.
            case HONEY -> l.fill(-2, -1, 4, 2, -1, 19, Blocks.HONEY_BLOCK);
            case DIRTROAD -> l.fill(-3,-1,3,3,-1,20,Blocks.DIRT_PATH);
            case CURB -> {
                l.fill(-3,-1,3,3,-1,11,Blocks.DIRT_PATH);
                l.fill(-3,0,12,3,0,30,Blocks.STONE);
            }
            case PAVERS -> {
                for (int z=3;z<24;z+=4) l.fill(-3,-1,z,3,-1,z+2,Blocks.DIRT_PATH);
            }
            case FARMROW -> l.fill(-3,-1,4,3,-1,21,Blocks.FARMLAND);
            case CARPETS -> {
                for (int z=3;z<21;z+=3) l.fill(-3,0,z,3,0,z+1,Blocks.CARPET.white());
            }
            case LOFT -> {
                l.fill(-3,0,3,3,0,21,Blocks.CARPET.white());
                l.fill(-3,2,3,3,2,21,Blocks.SMOOTH_QUARTZ);
            }
            case FLURRY, DRIFTS -> l.fill(-3,0,3,3,0,20,Blocks.SNOW);
            case FOOTPATH -> {
                l.fill(-3,-1,4,3,-1,9,Blocks.DIRT_PATH);
                l.fill(-3,0,11,3,0,16,Blocks.SNOW);
                l.fill(-3,0,20,3,0,25,Blocks.CARPET.white());
            }
            case SLIME -> l.fill(-3, -1, 4, 3, -1, 19, Blocks.SLIME_BLOCK);
            case WATER, DEPTH -> {
                // Keep the water contained so the current cannot change between trials.
                l.fill(-4, -2, 6, 4, -2, 15, Blocks.STONE);
                l.fill(-4, -1, 6, -4, 2, 15, Blocks.STONE);
                l.fill(4, -1, 6, 4, 2, 15, Blocks.STONE);
                l.fill(-3, -1, 7, 3, -1, 14, Blocks.WATER);
                if (this == DEPTH) l.boots("depth_strider");
            }
            case STAIRS -> {
                for (int i = 0; i < 4; i++) {
                    l.fill(-3, i, 6 + i, 3, i, 6 + i, Blocks.STONE_STAIRS);
                    l.fill(-3, i, 7 + i, 3, i, 24, Blocks.STONE);
                }
            }
            case ICE -> {
                l.fill(-3, -1, 5, 3, -1, 11, Blocks.PACKED_ICE);
                l.fill(-3, -1, 14, 3, -1, 20, Blocks.BLUE_ICE);
            }
            case BOOTS -> {
                l.fill(-3, -1, 4, 3, -1, 19, Blocks.SOUL_SOIL);
                l.boots("soul_speed");
            }
            case SLAB -> l.fill(-3, -1, 15, 3, -1, 19, Blocks.STONE_SLAB);
            case LAVA -> {
                // The ordinary executor must open the gate to enter the one-wide causeway.
                l.fill(-3, 0, 6, -1, 2, 6, Blocks.STONE);
                l.fill(1, 0, 6, 3, 2, 6, Blocks.STONE);
                l.fill(0, 2, 6, 0, 2, 6, Blocks.STONE);
                l.fill(0, 0, 6, 0, 0, 6, Blocks.WARPED_FENCE_GATE);
                l.fill(-3, -2, 6, 3, -2, 14, Blocks.STONE);
                l.fill(-2, -1, 7, -1, -1, 13, Blocks.LAVA);
                l.fill(1, -1, 7, 2, -1, 13, Blocks.LAVA);
                l.fill(-3, 0, 6, -3, 3, 14, Blocks.STONE);
                l.fill(3, 0, 6, 3, 3, 14, Blocks.STONE);
            }
            case GAP, PAUSEGAP, CANCELGAP -> l.fill(-3, -1, 9, 3, -1, 10, Blocks.AIR);
            case SURGE -> l.fill(-3,-1,15,3,-1,23,Blocks.BLUE_ICE);
            case LONGGAP -> l.fill(-3, -1, 10, 3, -1, 12, Blocks.AIR);
            case ICESTOP -> l.fill(-3, -1, 0, 3, -1, 26, Blocks.BLUE_ICE);
            case WALLRUB, WALLSLIDE, VINEBRUSH -> l.fill(-1,0,-2,-1,2,27,Blocks.STONE);
            case GRAZE, VINEGRAZE, BANKTURN, EDGETURN -> {
                l.fill(-6,-1,-3,3,-1,35,Blocks.STONE);
                if (this == GRAZE || this == VINEGRAZE) {
                    l.fill(-6,0,7,-1,2,30,Blocks.STONE);
                } else if (this == EDGETURN) {
                    l.fill(-6,-1,7,-1,-1,30,Blocks.AIR);
                } else {
                    l.fill(-6,-2,7,-1,-2,30,Blocks.STONE);
                    l.fill(-5,-1,7,-1,-1,30,Blocks.WATER);
                }
            }
            case BANKRUN -> {
                l.fill(-3,-2,-3,-1,-2,35,Blocks.STONE);
                l.fill(-2,-1,-2,-1,-1,34,Blocks.WATER);
            }
            case LEDGERUN -> {
                l.fill(-3,-1,-3,-1,-1,35,Blocks.AIR);
                l.fill(1,-1,-3,3,-1,35,Blocks.AIR);
            }
            case TUNNEL, SLOWZONE -> {
                l.fill(-1, 0, 1, -1, 2, 29, Blocks.STONE);
                l.fill(1, 0, 1, 1, 2, 29, Blocks.STONE);
                l.fill(0, 2, 1, 0, 2, 29, Blocks.STONE);
            }
            default -> {}
        }
        // Place the vines only after the supporting stone has been built.
        if (this == VINEGRAZE) l.fill(-1,0,6,-1,2,6,Blocks.VINE);
        if (vines()) l.fill(0,0,vineStart(),0,2,vineEnd(),Blocks.VINE);
        // A higher chase view separates the cyan forecast from the
        // player on straight runs. Timed non-recording starts are unchanged.
        int pitch=Boolean.getBoolean("soprano.lab.chase") ? 36 : 10;
        l.commands.append("tp Dev ").append(start.getX()+startOffset()).append(" 280 ").append(start.getZ()+startOffsetZ()).append(' ')
                .append(momentumTrial() ? 67 : forward() == 1 ? 0 : 180).append(' ').append(pitch).append('\n');
        // Alternating acknowledgments distinguish two otherwise identical setups.
        l.fill(-4, -1, -3, -4, -1, -3, enabled ? Blocks.EMERALD_BLOCK : Blocks.GOLD_BLOCK);
        Files.writeString(console, l.commands, StandardOpenOption.APPEND);
        return l;
    }

    final class Layout {
        private final StringBuilder commands = new StringBuilder();
        private final Map<BlockPos, Block> expected = new HashMap<>();
        private Path afterLoad;
        private int setupWait;

        private void interactionMap() {
            commands.append("gamemode survival Dev\n");
            fill(-16,-1,-4,16,-1,interactionEnd(),Blocks.STONE);
            if (needsStep()) wall(firstWall(),0,2);
            int rock = Course.this == SHORTROCK || Course.this == ROCK9 ? 3 : 5;
            if (stoneStep()) fill(0,0,rock,0,0,rock,Blocks.STONE);
            if (stoneBase()) fill(0,0,rock+3,0,0,rock+3,Blocks.STONE);
            if (shelves()) {
                for (int gap = 1; gap <= 6; gap++) {
                    int z = firstWall()-gap, height = shelfHeight(gap);
                    if (height > 0) fill(0,0,z,0,height-1,z,Course.this == STUMP || Course.this == STUMP4 ? Blocks.OAK_LOG : Blocks.STONE);
                }
            }
            if (Course.this == STAIRBEND) {
                commands.append("item replace entity Dev hotbar.0 with minecraft:cobblestone 1\n");
                commands.append("item replace entity Dev hotbar.1 with minecraft:cobblestone 31\n");
            } else if (startingBlocks() > 0) {
                commands.append("item replace entity Dev hotbar.0 with minecraft:cobblestone ").append(startingBlocks()).append('\n');
            }
            if (links()) {
                wall(12,0,2);
                if (Course.this == LINKHILL) wall(15,2,3);
                if (Course.this == LINKROCK) {
                    fill(0,2,15,0,2,15,Blocks.STONE);
                    fill(0,2,18,0,2,18,Blocks.STONE);
                }
                int top = goal.getY()-start.getY();
                int last = goal.getZ()-start.getZ()-10;
                wall(last-(hasBucket()?10:7), Course.this == LINKHILL ? 3 : 2, top-2);
                wall(last,top-2,top);
            } else if (!stepOnly()) {
                wall(needsStep() ? 28 : firstWall(), needsStep() ? 2 : 0, goal.getY()-start.getY());
            }
            if (Course.this == SHORTBEND || Course.this == VAULTBEND) {
                // A straight start is blocked. The player must approach the
                // short runway from the side without crossing the wall.
                fill(-16,0,1,3,5,1,Blocks.STONE);
            }
            if (Course.this == STACKTURN) {
                // Enter the last three floor cells from the side. The near
                // partitions are too tall for a shortcut onto the partition.
                fill(-16,0,6,2,5,8,Blocks.STONE);
                fill(-16,0,9,-1,5,11,Blocks.STONE);
                fill(1,0,10,16,5,11,Blocks.STONE);
            }
            if (hasBucket()) commands.append("item replace entity Dev hotbar.1 with minecraft:water_bucket\n");
        }

        private int interactionEnd() {
            return links() ? goal.getZ()-START.getZ()+5 : 44;
        }

        // Solid right up to the face. The side stairs give either planner a dry
        // way up without entering the nine-block clear area around the pour.
        private void wall(int distance, int floor, int top) {
            int face = start.getZ()-START.getZ() + forward()*distance;
            int end = forward() == 1 ? interactionEnd() : -4;
            fill(-16,floor,Math.min(face,end),16,top-1,Math.max(face,end),Blocks.STONE);
            for (int i=1; i<top-floor; i++) {
                int z = face - forward()*i;
                fill(12,floor,z,15,top-1-i,z,Blocks.STONE);
            }
        }

        // Only the goal is supplied to A*. The approach runs along Z and
        // the landing strip along X. Missing a landing falls onto the catch
        // floor, well below the allowed drop. This is an estimated layout.
        private void ravineMap() {
            int x=goal.getX()-START.getX(), z=goal.getZ()-START.getZ();
            if (Course.this.ordinal()>=LEDGE32.ordinal() && Course.this.ordinal()<=MIRROR43.ordinal()) {
                fill(0,-1,0,0,-1,0,Blocks.GRASS_BLOCK);
                fill(x,-1,z,x,-1,z,Blocks.GRASS_BLOCK);
                return;
            }
            int first=Course.this==SHORTRUN ? -2:-3;
            fill(0,-1,first,0,-1,z-5,Blocks.GRASS_BLOCK);
            if (Course.this==SLOWGAP) {
                // Slowness makes the setup hop fall short. The walk around
                // lasts longer than the failed-edge memory on a 20 TPS server.
                fill(-17,-1,first,0,-1,first,Blocks.GRASS_BLOCK);
                fill(-17,-1,first,-17,-1,60,Blocks.GRASS_BLOCK);
                fill(-17,-1,60,-11,-1,60,Blocks.GRASS_BLOCK);
                fill(-11,-1,12,-11,-1,60,Blocks.GRASS_BLOCK);
                fill(-11,-1,12,-5,-1,12,Blocks.GRASS_BLOCK);
                fill(-5,-1,12,-5,-1,60,Blocks.GRASS_BLOCK);
                fill(-5,-1,60,x,-1,60,Blocks.GRASS_BLOCK);
                fill(x,-1,z,x,-1,60,Blocks.GRASS_BLOCK);
                return;
            }
            int end=10*x;
            fill(Math.min(x,end),-1,z,Math.max(x,end),-1,z,Blocks.GRASS_BLOCK);
            // At the lip the only alternative is to back up first.
            int back=z==5 ? first : 0;
            fill(Math.min(0,end),-1,back,Math.max(0,end),-1,back,Blocks.GRASS_BLOCK);
            fill(end,-1,back,end,-1,z,Blocks.GRASS_BLOCK);
            if (Course.this==RAVINEROCK) fill(-3,2,z-3,4,4,z-2,Blocks.STONE);
            if (Course.this==BRUSHGAP) {
                fill(0,0,z-7,0,0,z-7,Blocks.SHORT_GRASS);
                fill(x,0,z,x,0,z,Blocks.SHORT_GRASS);
            }
        }

        private void tightMap() {
            if (Course.this == PURPLELOW || Course.this == PURPLEHIGH || Course.this == PURPLERISE) {
                // Open sky. The inside corner is the only change between low and high.
                fill(-6,-1,-3,16,-1,21,Blocks.STONE);
                fill(1,0,-3,Course.this == PURPLERISE ? 2 : 16,1,5,Blocks.STONE);
                if (Course.this != PURPLEHIGH) fill(1,1,5,1,1,5,Blocks.AIR);
                if (Course.this == PURPLERISE) {
                    // Keep the real rise separate from the low inside block.
                    fill(5,0,-3,16,0,21,Blocks.STONE);
                }
                return;
            }
            // Carve enclosed lanes so the planner cannot go around the outside.
            if (Course.this == TIGHTDIAG) {
                fill(-9,-1,-3,1,3,32,Blocks.STONE);
                fill(-8,0,-2,-1,3,13,Blocks.AIR);
                fill(0,0,14,0,3,31,Blocks.AIR);
                // Stagger the two supports across the end of the wall at (0,13).
                // The clear side is recessed one block, so there is no level L route.
                fill(-1,-2,14,-1,-2,14,Blocks.STONE);
                fill(-1,-1,14,-1,3,14,Blocks.AIR);
            } else if (Course.this == TIGHTPILLARS) {
                fill(-1,-1,-3,3,3,39,Blocks.STONE);
                fill(0,0,-2,0,3,38,Blocks.AIR);
                for (int z : new int[]{10,18,26}) {
                    fill(0,0,z+1,0,3,z+1,Blocks.STONE);
                    fill(1,0,z,2,3,z,Blocks.AIR);
                    fill(2,0,z+1,2,3,z+1,Blocks.AIR);
                    fill(1,0,z+2,2,3,z+2,Blocks.AIR);
                }
            } else if (Course.this == TIGHTSTEP) {
                fill(-15,-1,-3,1,4,17,Blocks.STONE);
                fill(0,0,-2,0,4,13,Blocks.AIR);
                fill(0,1,14,0,4,16,Blocks.AIR);
                fill(-14,1,16,-1,4,16,Blocks.AIR);
            } else {
                // (0,15) -> (1,16) edges around (1,15). The opposite cell
                // (0,16) is the only way through, including on the vine trial.
                fill(-1,-1,-3,15,3,17,Blocks.STONE);
                boolean low = Course.this == TIGHTHEAD || Course.this == TIGHTFOOT;
                int top = low ? 1 : 3;
                fill(0,0,-2,0,top,16,Blocks.AIR);
                fill(1,0,16,14,top,16,Blocks.AIR);
                if (low) {
                    int clear = Course.this == TIGHTHEAD ? 0 : 1;
                    fill(1,clear,15,1,clear,15,Blocks.AIR);
                }
                if (Course.this == TIGHTVINE) fill(0,3,16,0,3,16,Blocks.STONE);
            }
        }

        // Local height profiles from the reported turns, moved to the lab.
        // The goal is the only guidance given to the pathfinder.
        private void cornerMap() {
            if (oblique()) {
                fill(0,-1,0,0,-1,0,Blocks.STONE);
                if (Course.this==OBLIQUE || Course.this==MIRRORUP || Course.this==WIDEUP) {
                    int dx=goal.getX()-START.getX(), dz=goal.getZ()-START.getZ();
                    fill(dx,0,dz,dx,0,Course.this==WIDEUP ? dz+2 : dz,Blocks.STONE);
                } else {
                    fill(1,-1,0,1,-1,0,Blocks.GRASS_BLOCK);
                    fill(-1,-1,0,-1,-1,2,Blocks.STONE);
                    fill(-3,0,2,-3,0,2,Blocks.STONE);
                    fill(-3,1,5,-3,1,5,Blocks.STONE);
                    fill(-6,2,6,-6,2,6,Blocks.STONE);
                    if (Course.this==OFFSETNEO) {
                        fill(-15,2,6,-7,2,6,Blocks.STONE);
                        fill(-9,3,6,-8,4,6,Blocks.STONE);
                    }
                }
                return;
            }
            int[][] terrain=switch (Course.this) {
                case CLIFFTURN -> new int[][] {
                        { 4, 4, 4, 4, 4, 4, 4, 4, 4},
                        { 1, 3, 3, 4, 4, 4, 4, 4, 4},
                        {-2,-1, 0, 2, 4, 4, 4, 4, 4},
                        {-3,-2,-2,-1, 1, 3, 4, 4, 4},
                        {-5,-4,-4,-3,-2,-1, 0, 2, 4},
                        {-5,-5,-5,-5,-4,-3,-3,-1, 0},
                        {-5,-5,-5,-5,-5,-5,-5,-4,-3}
                };
                case SNOWTURN -> new int[][] {
                        { 0, 1, 2, 2, 2, 3, 3, 3, 3, 3},
                        { 0, 0, 1, 1, 2, 2, 3, 3, 3, 3},
                        {-1, 0, 0, 1, 1, 2, 2, 3, 3, 3},
                        {-1,-1,-1, 0, 0, 1, 2, 2, 2, 2},
                        {-1,-1,-1,-1, 0, 0, 1, 1, 1, 2},
                        { 0,-1,-2,-2,-1,-1, 0, 0, 0, 1},
                        { 0,-1,-2,-3,-3,-2,-2,-2,-1, 0},
                        { 0, 0,-3,-3,-3,-2,-2,-2,-2,-2},
                        {-1,-2,-4,-4,-4,-3,-2,-2,-2,-2},
                        {-2,-2,-5,-5,-5,-4,-2,-2,-2,-2}
                };
                case SNOWBEND -> new int[][] {
                        { 2, 1,-1,-2,-3,-4,-5,-5},
                        { 3, 1, 0,-1,-2,-3,-3,-4},
                        { 4, 2, 0,-1,-1,-1,-2,-2},
                        { 4, 3, 0, 0, 0, 0,-1,-1},
                        { 4, 3, 1, 0, 0, 0,-1,-1},
                        { 4, 3, 1, 1, 0, 0, 0,-1},
                        { 4, 3, 1, 1, 1, 0, 0,-1},
                        { 4, 3, 2, 1, 1, 0, 0, 0}
                };
                case SNOWLIP -> new int[][] {
                        { 2, 2, 1, 1, 0,-1,-2},
                        { 2, 1, 1, 1, 0,-1,-2},
                        { 1, 0, 0, 0,-1,-2,-3},
                        { 0,-1,-1,-2,-3,-3,-4},
                        {-2,-3,-4,-5,-5,-5,-5}
                };
                default -> throw new IllegalStateException(id);
            };
            for (int row=0; row<terrain.length; row++) {
                for (int col=0; col<terrain[row].length; col++) {
                    int h=terrain[row][col], z=row-2;
                    int x=Course.this==CLIFFTURN ? col-2 : (Course.this==SNOWLIP ? 3 : 2)-col;
                    if (h<=-5) continue;
                    fill(x,-5,z,x,h-1,z,Blocks.STONE);
                    if (Course.this!=CLIFFTURN) fill(x,h,z,x,h,z,Blocks.SNOW);
                }
            }
        }

        /** The safe side alternates. Landing heights and gap widths are
         * implicit in the blocks, never sent to the controller as instructions. */
        private void neoMap() {
            if (Course.this==NEOSPEED) commands.append("effect give Dev minecraft:speed 120 1 true\n");
            if (Course.this==NEOSLOW) commands.append("effect give Dev minecraft:slowness 120 0 true\n");
            int dx=goal.getX()-START.getX(), dz=goal.getZ()-START.getZ();
            int end=Math.max(Math.abs(dx),dz);
            int[] walls=switch (Course.this) {
                // Each tuple gives the first wall column, last column and open side.
                case NEEDLE -> new int[]{1,1,1};
                case NEEDLEPAIR -> new int[]{1,2,-1};
                case BACKTOBACK -> new int[]{1,1,-1, 3,4,1, 6,7,-1};
                case NEOSNAKE -> new int[]{3,3,1, 6,7,-1, 10,10,1};
                case RAILNEO -> new int[]{7,8,-1};
                case NEODOUBLE,REVERSED,NEOSPEED -> new int[]{4,5,-1};
                case NEOLEFT,NEOSLOW -> new int[]{4,4,1};
                default -> new int[]{4,4,-1};
            };
            for (int i=0;i<=end;i++) {
                int x=i*Integer.signum(dx), z=i*Integer.signum(dz);
                int dir=0;
                for (int j=0;j<walls.length;j+=3) if (i>=walls[j] && i<=walls[j+1]) dir=walls[j+2];
                if (dir!=0) {
                    int ex=x-2*dir*Integer.signum(dz), ez=z+2*dir*Integer.signum(dx);
                    fill(Math.min(x,ex),-1,Math.min(z,ez),Math.max(x,ex),3,Math.max(z,ez),Blocks.CONCRETE.orange());
                    continue;
                }
                if (Course.this==RAILNEO && (i==3 || i==5 || i==10 || i==12)) continue;
                Block floor=i==end ? Blocks.CONCRETE.lime():Blocks.SMOOTH_QUARTZ;
                if (Course.this==RAILNEO && i==4) floor=Blocks.OAK_FENCE;
                if (Course.this==RAILNEO && i==11) floor=Blocks.GLASS_PANE;
                fill(x,-1,z,x,-1,z,floor);
            }
        }

        // The end of these runs is above or below the starting surface.
        // A direct route must still be possible when the side is blocked.
        private void downhillMap() {
            int[] lips=switch (Course.this) {
                case LONELEDGE -> new int[]{12};
                case EARLYDROP -> new int[]{3};
                case TERRACES -> new int[]{7,18,29,40};
                case DESCENDERS -> new int[]{9,16,21,30};
                case DROPSPEED -> new int[]{8,19,31};
                case DROPLIFT -> new int[]{8,21,34};
                case DROPCROSS -> new int[]{6,13,21};
                case DROPTIGHT -> new int[]{11,12,13,14};
                case DROPROOF -> new int[]{11,23};
                case DROPSTOP -> new int[]{16};
                case DROPWALK -> new int[]{7,17};
                case DROPTURN -> new int[]{12};
                default -> throw new IllegalStateException(id);
            };
            int right=Course.this==DROPCROSS ? 18:4;
            // Solid platforms with no gaps. The lower platform leaves
            // plenty of room beyond the stop target to expose overshoot.
            for (int i=0;i<=lips.length;i++) {
                int from=i==0 ? -3:lips[i-1], to=i==lips.length ? 55:lips[i]-1;
                fill(-4,-1-i,from,right,-1-i,to,Blocks.STONE);
            }
            if (Course.this==DROPROOF) {
                for (int i=0;i<lips.length;i++) {
                    fill(-4,2-i,lips[i]-5,4,2-i,lips[i]+2,Blocks.SMOOTH_QUARTZ);
                }
            }
            if (Course.this==DROPTURN) {
                fill(1,0,-3,4,3,11,Blocks.STONE);
                fill(-4,-1,15,13,3,15,Blocks.STONE);
                fill(5,-2,12,13,-2,14,Blocks.STONE);
            }
        }

        private void gradeMap() {
            int rise=goal.getY()-start.getY();
            int first=switch (Course.this) {
                case RIGHTGRADE -> 26;
                case LEFTGRADE -> 32;
                case TWINRISE -> 22;
                case TREELINE -> 14;
                case HIGHPASS -> 33;
                case DOWNBANK -> 29;
                case DOWNCUT -> 18;
                case LOWPASS -> 30;
                default -> throw new IllegalStateException(id);
            };
            if (rise>0) {
                for (int i=0;i<rise;i++) fill(-18,i,first+i*11,18,i,53,Blocks.SMOOTH_QUARTZ);
            } else {
                fill(-18,rise-1,first,18,-2,53,Blocks.STONE);
                for (int i=0;i>rise;i--) fill(-18,i-1,first-i*12,18,i-1,53,Blocks.AIR);
            }
            switch (Course.this) {
                case RIGHTGRADE -> terrace(-6,9,0,17,1);
                case LEFTGRADE -> terrace(-1,11,9,25,2);
                case TWINRISE -> terrace(-10,10,3,26,3);
                case TREELINE -> {
                    terrace(-6,5,1,12,2);
                    for (int x:new int[]{-5,1}) {
                        fill(x,1,21,x,4,21,Blocks.OAK_LOG);
                        fill(x-2,3,19,x+2,5,23,Blocks.OAK_LEAVES);
                    }
                }
                case HIGHPASS -> terrace(-9,14,7,27,3);
                case DOWNBANK -> terrace(0,7,11,20,1);
                case DOWNCUT -> {
                    fill(-6,-1,18,1,-1,32,Blocks.STONE);
                    fill(-6,-2,30,1,-2,33,Blocks.STONE);
                }
                case LOWPASS -> channel(-8,10,2,25);
                default -> throw new IllegalStateException(id);
            }
        }

        private void terrace(int left, int from, int right, int to, int levels) {
            for (int i=0;i<levels;i++) fill(left+i,i,from+i,right-i,i,to-i,Blocks.MOSS_BLOCK);
        }

        private void channel(int left, int from, int right, int to) {
            fill(left,-3,from,right,-2,to,Blocks.STONE);
            fill(left,-1,from,right,-1,to,Blocks.AIR);
            fill(left+1,-2,from+1,right-1,-2,to-1,Blocks.AIR);
        }

        private void iceMap() {
            // Approach the lip at running speed. Some starts already have
            // momentum from stone before the last three slippery blocks.
            fill(-1,-1,-3,1,-1,7,Blocks.SMOOTH_QUARTZ);
            Block from=switch (Course.this) {
                case FLOE, BLUETOP -> Blocks.SMOOTH_QUARTZ;
                case FROSTBITE, CRYSTAL -> Blocks.ICE;
                case COLDRAIL, ICERISER -> Blocks.PACKED_ICE;
                default -> Blocks.BLUE_ICE;
            };
            fill(-1,-1,Course.this==SLICK ? -3:5,1,-1,7,from);
            if (Course.this==ICERISER) {
                fill(-1,-1,8,1,0,18,Blocks.STONE);
            } else if (Course.this==COLDRAIL || Course.this==CRYSTAL) {
                Block landing=Course.this==COLDRAIL ? Blocks.OAK_FENCE:Blocks.GLASS_PANE;
                for (int i=9;i<=13;i+=2) fill(0,-1,i,0,-1,i,landing);
            } else if (Course.this==FLOE || Course.this==BLUETOP) {
                Block landing=Course.this==FLOE ? Blocks.ICE:Blocks.BLUE_ICE;
                for (int i=10;i<=16;i+=3) fill(0,-1,i,0,-1,i,landing);
            } else if (Course.this==FROSTBITE) {
                fill(0,-1,10,0,-1,12,Blocks.PACKED_ICE);
            } else if (Course.this==ICETURN) {
                fill(1,-1,9,1,-1,9,Blocks.STONE);
                fill(3,-1,10,3,-1,10,Blocks.ICE);
                fill(4,-1,12,4,-1,12,Blocks.STONE);
            } else {
                fill(-1,-1,11,1,-1,14,Blocks.STONE);
            }
            finishPlatform();
        }

        private void circuitMap(Path maps) throws IOException {
            int count=0;
            for (String row:Files.readAllLines(maps)) {
                String[] p=row.strip().split("\\s+");
                if (!p[0].equals(id)) continue;
                if (p.length!=5 && p.length!=8) throw new IOException(row);
                Block block=BuiltInRegistries.BLOCK.getOptional(
                        net.minecraft.resources.Identifier.withDefaultNamespace(p[1]))
                        .orElseThrow(() -> new IOException(row));
                int x=Integer.parseInt(p[2]), y=Integer.parseInt(p[3]), z=Integer.parseInt(p[4]);
                if (p.length==5) fill(x,y,z,x,y,z,block);
                else fill(x,y,z,Integer.parseInt(p[5]),Integer.parseInt(p[6]),Integer.parseInt(p[7]),block);
                count++;
            }
            if (count==0 || expected.get(goal.below())!=Blocks.CONCRETE.lime()) {
                throw new IOException("Missing circuit or finish for "+id);
            }
        }

        private void parkourMap() {
            if (iceJump()) {
                iceMap();
                return;
            }
            if (neo()) {
                neoMap();
                return;
            }
            if (boostedPosts()) {
                commands.append("effect give Dev minecraft:jump_boost 120 1 true\n");
            }
            fill(-1,-1,-2,1,-1,3,Blocks.SMOOTH_QUARTZ);
            if (skyline() || switches()) {
                skylineMap();
                finishPlatform();
                return;
            }
            // A failure is recorded before the player reaches the catch floor.
            int[][] chain=switch (Course.this) {
                case LONGPOST -> new int[][]{{0,6},{0,9},{0,12},{0,15}};
                case POSTSNAKE -> new int[][]{{0,5},{1,7},{2,9},{1,11},{0,13}};
                case SKYHOOK,PANEHOOK -> new int[][]{{0,5},{0,7},{2,7},{4,7},{4,9},{4,11}};
                case SCISSORS -> new int[][]{{0,5},{2,7},{0,9},{2,11},{0,13}};
                case PRECISION -> new int[][]{{0,7},{0,11},{0,15}};
                case TIGHTROPE -> new int[][]{};
                default -> new int[][]{{0,5},{0,7},{0,9},{0,11},{0,13}};
            };
            if (Course.this==TIGHTROPE) fill(0,-1,5,0,-1,15,Blocks.OAK_FENCE);
            for (int j=0;j<chain.length;j++) {
                Block b=switch (Course.this) {
                    case WALLRUN -> Blocks.COBBLESTONE_WALL;
                    case PANERUN,PANEHOOK -> Blocks.GLASS_PANE;
                    case POSTMIX -> new Block[]{Blocks.OAK_FENCE,Blocks.GLASS_PANE,Blocks.COBBLESTONE_WALL,
                            Blocks.CONCRETE.cyan(),Blocks.OAK_FENCE}[j];
                    case PRECISION,SKYHOOK,SCISSORS -> j%2==0 ? Blocks.CONCRETE.cyan() : Blocks.CONCRETE.orange();
                    default -> Blocks.OAK_FENCE;
                };
                int x=chain[j][0], z=chain[j][1];
                fill(x,-1,z,x,-1,z,b);
            }
            if (Course.this!=POSTFINISH) finishPlatform();
        }

        private void finishPlatform() {
            int x=goal.getX()-start.getX(),z=goal.getZ()-start.getZ(),y=goal.getY()-start.getY()-1;
            fill(x-1,y,z-3,x+1,y,z+2,Blocks.SMOOTH_QUARTZ);
            fill(x,y,z,x,y,z,Blocks.CONCRETE.lime());
        }

        private void skylineMap() {
            // Entries are x, nominal standing height and z. Fence and
            // wall tops add half a block. Bottom slabs subtract half.
            int[][] landings=switch (Course.this) {
                case PILLARS -> new int[][]{{0,1,5},{0,1,7},{0,2,9},{0,2,11},{0,3,13},{0,3,15}};
                case STEPRAIL -> new int[][]{{0,0,5},{0,1,7},{0,1,9},{0,2,11},{0,2,13},{0,3,15}};
                case GLASSCLIMB -> new int[][]{{0,0,5},{1,1,7},{2,1,9},{3,2,11},{4,2,13},{4,3,15}};
                case PINWHEEL -> new int[][]{{0,1,5},{2,1,5},{4,2,5},{4,2,7},{4,3,9},{2,3,9},{2,4,11}};
                case SKYZIG -> new int[][]{{0,0,5},{2,0,7},{0,0,9},{-2,0,11},{0,0,13},{2,0,15}};
                case ARCHTOPS, SLABHOPS -> new int[][]{{0,0,5},{0,0,7},{0,0,9},{0,0,11},{0,0,13},{0,0,15}};
                case CROWN -> new int[][]{{0,0,5},{2,0,6},{3,1,8},{5,1,9},{6,1,11},{4,2,12},{4,2,14}};
                case CROSSBARS -> new int[][]{{0,0,5},{1,0,8},{-1,0,10},{0,0,13},{1,0,16}};
                case LEFTWING -> new int[][]{{0,0,5},{-2,0,6},{-4,0,7},{-6,0,8},{-6,0,10},{-6,0,12}};
                case STAGGER -> new int[][]{{1,0,5},{-1,0,7},{0,0,10},{-2,0,12},{0,0,14},{-1,0,16}};
                case HAIRPIN -> new int[][]{{0,0,6},{0,0,9},{0,0,12},{2,0,12},{3,0,10},{5,0,9},{5,0,12}};
                case SAWRAIL -> new int[][]{{0,0,5},{0,1,7},{0,2,9},{0,1,11},{0,0,13},{0,1,15}};
                case GLASSDROP -> new int[][]{{0,1,5},{1,2,7},{2,2,9},{3,1,11},{4,0,13},{3,0,15}};
                case WALLBACK -> new int[][]{{0,0,5},{1,1,7},{0,2,9},{-1,1,11},{-2,1,13},{-3,0,15}};
                case SLABRIDGE -> new int[][]{{0,1,5},{0,2,7},{0,3,9},{0,2,11},{0,1,13},{0,1,15}};
                case MIXEDDROP -> new int[][]{{0,0,5},{1,1,7},{2,2,9},{3,1,11},{2,1,13},{2,0,15}};
                case QUARTERTURN -> new int[][]{{0,1,5},{0,2,7},{2,2,7},{4,1,7},{6,0,7},{6,0,10}};
                case CRESCENT -> new int[][]{{0,0,5},{-1,1,7},{-3,2,8},{-5,1,9},{-7,0,10}};
                case LOOPRAIL -> new int[][]{{0,0,5},{0,1,7},{0,2,9},{2,2,10},{4,1,9},{6,1,8},{7,0,10}};
                case HIGHRAIL -> new int[][]{{0,0,5},{1,1,7},{2,2,9},{2,1,11},{1,0,13},{1,0,15}};
                case HIGHGLASS -> new int[][]{{0,1,5},{-1,0,7},{-2,1,9},{-3,2,11},{-2,1,13},{-2,0,15}};
                default -> throw new IllegalStateException(id);
            };
            for (int i=0;i<landings.length;i++) {
                int x=landings[i][0],y=landings[i][1]-1,z=landings[i][2];
                Block material=switch (Course.this) {
                    case STEPRAIL -> i%2==0 ? Blocks.OAK_FENCE : Blocks.SMOOTH_QUARTZ;
                    case GLASSCLIMB,LEFTWING -> Blocks.GLASS_PANE;
                    case SKYZIG,HAIRPIN,CROSSBARS -> Blocks.OAK_FENCE;
                    case CROWN -> Blocks.COBBLESTONE_WALL;
                    case SLABHOPS -> i%2==0 ? Blocks.STONE_SLAB : Blocks.SMOOTH_QUARTZ;
                    case STAGGER -> switch (i%3) {
                        case 0 -> Blocks.GLASS_PANE;
                        case 1 -> Blocks.OAK_FENCE;
                        default -> Blocks.COBBLESTONE_WALL;
                    };
                    case SAWRAIL, LOOPRAIL, HIGHRAIL -> Blocks.OAK_FENCE;
                    case GLASSDROP, QUARTERTURN, HIGHGLASS -> Blocks.GLASS_PANE;
                    case WALLBACK, CRESCENT -> Blocks.COBBLESTONE_WALL;
                    case SLABRIDGE -> Blocks.STONE_SLAB;
                    case MIXEDDROP -> switch (i) {
                        case 0,3 -> Blocks.OAK_FENCE;
                        case 1,4 -> Blocks.GLASS_PANE;
                        case 2 -> Blocks.SMOOTH_QUARTZ;
                        default -> Blocks.COBBLESTONE_WALL;
                    };
                    default -> i%2==0 ? Blocks.CONCRETE.cyan() : Blocks.CONCRETE.orange();
                };
                int width=Course.this==CROSSBARS ? 1 : 0;
                fill(x-width,y,z,x+width,y,z,material);
                if (Course.this==ARCHTOPS && i%2==0) fill(-1,3,z,1,3,z+1,Blocks.SMOOTH_QUARTZ);
            }
        }

        private void elbowMap() {
            int at=goal.getZ()-start.getZ(), side=Integer.signum(goal.getX()-start.getX());
            int end=goal.getX()-start.getX()+3*side, left=Math.min(side,end), right=Math.max(side,end);
            boolean shelf=goal.getY()==start.getY();
            // The incoming corridor is one block wide. The exit is on the
            // other side of a solid inside wall. Do not leave a bypass.
            fill(0,-1,-3,0,-1,at-1,Blocks.STONE);
            fill(-side,-1,-3,-side,3,at+1,Blocks.STONE);
            fill(left,-1,-3,right,3,at-1,Blocks.STONE);
            fill(Math.min(0,end),-1,at+1,Math.max(0,end),3,at+1,Blocks.STONE);
            int floor=shelf ? -2:-1;
            fill(0,floor,at,0,floor,at,Blocks.STONE);
            fill(left,-1,at,right,shelf ? -1:0,at,Blocks.STONE);
            if (Course.this==BENDROOF || Course.this==BENDBOOST) {
                // Just enough room for the head above the higher floor.
                fill(Math.min(0,end),3,-3,Math.max(0,end),3,at,Blocks.STONE);
            }
        }

        private void rises(int first, int depth) {
            int end = goal.getZ() - start.getZ() + 3;
            fill(-2,-1,-3,2,-1,end,Blocks.STONE);
            for (int i = 0; i < goal.getY() - start.getY(); i++) {
                int face = first + i * depth;
                fill(-2,i,face,2,i,end,Blocks.STONE);
                if (Course.this == STEPROOF || beam()) {
                    // Three clear blocks at takeoff, two over the new tread.
                    fill(-2,i+3,face-depth+1,2,i+3,face,Blocks.STONE);
                }
            }
        }

        private void current() {
            // Source blocks only. Let the ordinary server fluid ticks set
            // every level, then wait for the far edge before pathing.
            if (across()) {
                int side=Course.this==RIGHTFLOW ? 1:-1;
                int west=side<0 ? -6:-3, east=side<0 ? 3:6;
                fill(west,-2,-3,east,-2,32,Blocks.STONE);
                fill(west,-1,-3,east,-1,6,Blocks.STONE);
                fill(west,-1,7,west,3,32,Blocks.STONE);
                fill(east,-1,7,east,3,32,Blocks.STONE);
                fill(5*side,-1,7,5*side,-1,13,Blocks.WATER);
            } else {
                fill(-4,-3,-3,4,-3,32,Blocks.STONE);
                fill(-4,-2,-3,4,-1,6,Blocks.STONE);
                fill(-4,-2,7,-4,3,32,Blocks.STONE);
                fill(4,-2,7,4,3,32,Blocks.STONE);
                if (Course.this==STONYRUN) fill(-3,-2,16,0,1,18,Blocks.STONE);
                if (Course.this==MILLRACE) fill(-3,1,8,3,1,19,Blocks.STONE);
                fill(-3,-2,6,3,-2,6,Blocks.WATER);
            }
            if (waterBoots()) boots("depth_strider");
        }

        private boolean currentReady(ClientLevel level) {
            int side=Course.this==RIGHTFLOW ? 1:-1;
            for (int i=1;i<=7;i++) {
                for (int j=-3;j<=3;j++) {
                    BlockPos pos=across() ? START.offset((5-i)*side,-1,10+j):START.offset(j,-2,6+i);
                    var state=level.getBlockState(pos);
                    if (!state.is(Blocks.WATER) || state.getValue(LiquidBlock.LEVEL)!=i) return false;
                }
            }
            return true;
        }

        private void boots(String enchantment) {
            commands.append("item replace entity Dev weapon.mainhand with minecraft:diamond_boots\n")
                    .append("enchant Dev minecraft:").append(enchantment).append(" 3\n")
                    .append("item replace entity Dev armor.feet from entity Dev weapon.mainhand\n")
                    .append("item replace entity Dev weapon.mainhand with minecraft:air\n");
        }

        private static String coords(int x, int y, int z) {
            return (START.getX() + x) + " " + (START.getY() + y) + " " + (START.getZ() + z);
        }

        private void fill(int x, int y, int z, int endX, int endY, int endZ, Block block) {
            commands.append("fill ").append(coords(x, y, z))
                    .append(' ').append(coords(endX, endY, endZ))
                    .append(' ').append(BuiltInRegistries.BLOCK.getKey(block));
            if (block == Blocks.STONE_STAIRS) commands.append("[facing=south]");
            if (block == Blocks.LADDER) commands.append("[facing=north]");
            if (block == Blocks.VINE) commands.append(x == 0 ? "[west=true]" : "[south=true]");
            if (block == Blocks.OAK_LEAVES) commands.append("[persistent=true]");
            if (block == Blocks.STONE_SLAB) commands.append("[type=bottom]");
            if (block == Blocks.FARMLAND) commands.append("[moisture=7]");
            if (block == Blocks.SNOW) commands.append(Course.this==FLURRY || corners() ? "[layers=1]" : "[layers=2]");
            commands.append('\n');
            for (int i = x; i <= endX; i++) {
                for (int j = y; j <= endY; j++) {
                    for (int k = z; k <= endZ; k++) expected.put((circuit() ? start : START).offset(i, j, k), block);
                }
            }
        }

        boolean ready(ClientLevel level, LocalPlayer p) throws IOException {
            if (!level.hasChunkAt(goal) || !level.hasChunkAt(start)) return false;
            if (afterLoad != null) {
                Files.writeString(afterLoad, commands, StandardOpenOption.APPEND);
                afterLoad = null;
                return false;
            }
            if (Course.this == MINE && !p.getInventory().getItem(0).is(Items.DIAMOND_PICKAXE)) return false;
            if (Course.this == BRIDGE && !p.getInventory().getItem(0).is(Items.DIRT)) return false;
            if (bucketLanding() && !p.getInventory().getItem(0).is(Items.WATER_BUCKET)) return false;
            if (Course.this == STAIRBEND) {
                ItemStack first = p.getInventory().getItem(0);
                ItemStack second = p.getInventory().getItem(1);
                if (!first.is(Items.COBBLESTONE) || first.getCount()!=1
                        || !second.is(Items.COBBLESTONE) || second.getCount()!=31) return false;
            } else if (interaction()) {
                ItemStack blocks = p.getInventory().getItem(0);
                if (startingBlocks() > 0 ? !blocks.is(Items.COBBLESTONE) || blocks.getCount()!=startingBlocks() : !blocks.isEmpty()) return false;
                ItemStack bucket = p.getInventory().getItem(1);
                if (hasBucket() ? !bucket.is(Items.WATER_BUCKET) : !bucket.isEmpty()) return false;
            }
            ItemStack boots = p.getItemBySlot(EquipmentSlot.FEET);
            if (Course.this == BOOTS || waterBoots()
                    ? !boots.is(Items.DIAMOND_BOOTS) || !boots.isEnchanted() : !boots.isEmpty()) {
                return false;
            }
            double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
            if ((Course.this == SPEED || Course.this == BLUEBOOST || Course.this == TURNSPEED
                    || Course.this == STEPSPEED || Course.this == BENDSPEED || Course.this == SHELFSPEED
                    || Course.this == NEOSPEED || Course.this == BEAMSPEED || Course.this == DROPSPEED
                    || Course.this == SPEEDGAP || kit.equals("SPEED_II")) != (speed > 0.13)
                    || (Course.this == SLOWNESS || Course.this == BENDSLOW || Course.this == NEOSLOW
                            || Course.this == BEAMSLOW || Course.this == SLOWGAP || kit.equals("SLOWNESS")) != (speed < 0.095)
                    || (Course.this == BOOST || Course.this == SLIMEGAPS || Course.this == TURNBOOST
                            || Course.this == BENDBOOST || Course.this == BEAMHIGH || Course.this == DROPLIFT || lowBoost() || boostedPosts() || kit.equals("JUMP_II"))
                    != p.hasEffect(MobEffects.JUMP_BOOST)
                    || beam() && p.hasEffect(MobEffects.JUMP_BOOST)
                            && p.getEffect(MobEffects.JUMP_BOOST).getAmplifier()!=(lowBoost()?0:1)
                    || boostedPosts() && p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE)<5
                    || (Course.this == FLOAT || Course.this == LONGFLOAT || Course.this == BLUEFLOAT)
                    != p.hasEffect(MobEffects.SLOW_FALLING)
                    || waterBoots() != (p.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY) > 0.9)) {
                return false;
            }
            if (stream() && !currentReady(level)) return false;
            if (stoneTrial() && p.getInventory().getItem(0).getCount()!=32) return false;
            if (Course.this==FLOWHOP && !level.getBlockState(START.offset(0,0,10)).is(Blocks.WATER)) return false;
            if (Course.this==FLOWSKIP && !level.getBlockState(START.offset(0,0,12)).is(Blocks.WATER)) return false;
            if (waterfall() && (!level.getFluidState(streamSource()).isSource()
                    || !level.getBlockState(START.offset(0,0,6)).is(Blocks.WATER))) return false;
            for (var e : expected.entrySet()) {
                if (!level.hasChunkAt(e.getKey()) || !level.getBlockState(e.getKey()).is(e.getValue())) {
                    if (++setupWait==300) System.out.println("SOPRANO_COURSE_WAIT " + e.getKey() + " need="
                            + e.getValue() + " have=" + level.getBlockState(e.getKey()));
                    return false;
                }
            }
            return !vines() || vinesIntact(level);
        }
    }
}
