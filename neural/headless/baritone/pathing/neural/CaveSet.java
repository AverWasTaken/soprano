/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

import static baritone.pathing.neural.Trials.Loadout.*;

/** Static, dry floor masks from generated 26.4 terrain. No game code or world files are needed. */
final class CaveSet {
    private static final int WIDTH = 192;
    private static final int HEIGHT = 128;
    private static final int FAMILIES = 4;
    private static final Material[] BLOCK = {Material.AIR, Material.STONE, Material.UNKNOWN};
    private static final Map<Course.Split, List<List<Layout>>> SETS = new EnumMap<>(Course.Split.class);

    // Store one copy of the terrain per world. Keep the route in local grid
    // coordinates so a lane can take an arbitrary heading in the same cave.
    private record Layout(byte[] cells, byte[] path, int dx, int dz, int dy, int world) {
        private int source(int x, int z, int y) {
            return ((x+dx)*WIDTH + z+dz)*HEIGHT + y+dy;
        }

        void place(Course c, boolean flip) {
            for (int x=-18; x<22; x++) for (int z=-5; z<40; z++) {
                int index = source(x,z,-5);
                for (int y=-5; y<11; y++) {
                    int value = cells[index++];
                    if (value != 0) c.world.put(flip ? 3-x : x,y,z,BLOCK[value]);
                }
            }
            for (int i=0; i<path.length; i+=3) {
                int x=(path[i]&255)-dx, z=(path[i+1]&255)-dz, y=(path[i+2]&255)-dy;
                if (flip) x=3-x;
                if (i==0) {
                    c.guide.start(x+0.5,y,z+0.5);
                    c.low=y;
                } else {
                    c.point(x,y,z);
                    c.low=Math.min(c.low,y);
                }
            }
        }
    }

    private static Layout layout(byte[] cells, DataInputStream input, int world) throws IOException {
        int n = input.readUnsignedByte();
        if (n < 12 || n > 33) throw new IOException("Invalid cave route length");
        byte[] path = new byte[3*n];
        input.readFully(path);
        int minX=WIDTH, maxX=0, minZ=WIDTH, maxZ=0, minY=HEIGHT, maxY=0;
        for (int i=0; i<path.length; i+=3) {
            int x=path[i]&255, z=path[i+1]&255, y=path[i+2]&255;
            if (x<22 || x>=WIDTH-22 || z<23 || z>=WIDTH-23 || y<10 || y>=113) {
                throw new IOException("Cave route beyond the captured terrain");
            }
            int here=(x*WIDTH+z)*HEIGHT+y;
            if (cells[here-1]!=1 || cells[here]!=0 || cells[here+1]!=0) {
                throw new IOException("Cave route without standing clearance");
            }
            if (i!=0) {
                int x0=path[i-3]&255, z0=path[i-2]&255, y0=path[i-1]&255;
                int width=Math.abs(x-x0), depth=Math.abs(z-z0);
                if (Math.max(width,depth)!=1 || Math.abs(y-y0)>1 || (width+depth==2 && y!=y0)) {
                    throw new IOException("Discontinuous cave route");
                }
                if (y>y0 && cells[(x0*WIDTH+z0)*HEIGHT+y0+2]!=0 || y<y0 && cells[here+2]!=0) {
                    throw new IOException("Blocked step");
                }
                if (width+depth==2) {
                    int a=(x0*WIDTH+z)*HEIGHT+y, b=(x*WIDTH+z0)*HEIGHT+y;
                    if (cells[a]!=0 || cells[a+1]!=0 || cells[b]!=0 || cells[b+1]!=0
                            || cells[a-1]!=1 || cells[b-1]!=1) throw new IOException("Clipped corner");
                }
            }
            minX=Math.min(minX,x); maxX=Math.max(maxX,x);
            minZ=Math.min(minZ,z); maxZ=Math.max(maxZ,z);
            minY=Math.min(minY,y); maxY=Math.max(maxY,y);
        }
        if (maxY-minY>8) throw new IOException("Cave too tall for the simulator window");
        return new Layout(cells,path,(minX+maxX)/2-1,(minZ+maxZ)/2-17,(minY+maxY)/2-2,world);
    }

    private static List<List<Layout>> read(Course.Split split) {
        // File IDs follow the order in terrain_worlds.SEEDS. They differ
        // from the split IDs used to seed individual simulated episodes.
        int id = switch (split) {
            case train, validation, test -> split.ordinal();
            case cave_audit -> 3;
            case cave_reserve -> 4;
            default -> throw new IllegalArgumentException("Expected a folded cave split");
        };
        String resource="/terrain/"+split.name().replace("cave_","")+".scv.gz";
        InputStream bytes=CaveSet.class.getResourceAsStream(resource);
        if (bytes==null) throw new IllegalStateException("Missing "+resource+". Build the bundle with --caves.");
        var groups=new ArrayList<List<Layout>>();
        for (int i=0; i<FAMILIES; i++) groups.add(new ArrayList<>());
        try (var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(bytes)))) {
            if (in.readInt()!=0x53435631 || in.readUnsignedByte()!=id) {
                throw new IOException("Wrong mask format or split");
            }
            int worlds=in.readUnsignedByte();
            if (worlds<1 || worlds>8) throw new IOException("Invalid number of masks");
            for (int i=0; i<worlds; i++) {
                byte[] cells=new byte[WIDTH*WIDTH*HEIGHT];
                in.readFully(cells);
                for (byte v:cells) if (v<0 || v>=BLOCK.length) throw new IOException("Invalid material");
                for (var group:groups) {
                    int count=in.readInt();
                    if (count<0 || count>4096) throw new IOException("Invalid number of paths");
                    for (int j=0; j<count; j++) group.add(layout(cells,in,i));
                }
            }
            if (in.read()!=-1 || groups.stream().anyMatch(List::isEmpty)) throw new IOException("Invalid cave set");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load "+resource,e);
        }
        // Small evaluation batches still cover several worlds.
        Random order=new Random(26412);
        for (var group:groups) Collections.shuffle(group,order);
        return groups;
    }

    private static synchronized List<List<Layout>> get(Course.Split split) {
        return SETS.computeIfAbsent(split,CaveSet::read);
    }

    static Body build(Course c, SplittableRandom rng, Course.Split split, int lane) {
        var family = get(split).get(c.kind.ordinal()-Course.FIRST_CAVE);
        boolean train=split==Course.Split.train;
        int index=train ? rng.nextInt(family.size()) : (lane/FAMILIES)%family.size();
        family.get(index).place(c,train && rng.nextBoolean());
        c.kit = switch (rng.nextInt(16)) {
            case 0 -> SPEED_II;
            case 1 -> SLOWNESS;
            case 2 -> HUNGRY;
            case 3 -> JUMP_II;
            default -> NORMAL;
        };
        Body b = new Body();
        Loadouts.apply(b,c.kit);
        Guide g=c.guide;
        b.x=g.x(0)+rng.nextDouble(-0.185,0.185);
        b.y=g.y(0);
        b.z=g.z(0)+rng.nextDouble(-0.185,0.185);
        double forward=rng.nextDouble(0,0.135), side=rng.nextDouble(-0.035,0.035);
        double x=g.x(1)-g.x(0), z=g.z(1)-g.z(0), length=Math.hypot(x,z);
        b.vx=(x*forward+z*side)/length;
        b.vz=(z*forward-x*side)/length;
        b.vy=-b.gravity*b.airDrag(0.98f);
        b.ground=b.vertical=true;
        b.sprintAllowed=rng.nextInt(16)!=0;
        c.limit=(int)(g.length()*14+90);
        return b;
    }

    // The training mask omits the absolute world coordinates. Restore the
    // source tile's offset for a manual or automated server regression.
    private static void locate(Course.Split split, int lane) {
        int firstSeed = switch (split) {
            case cave_validation -> 26040201;
            case cave_test -> 26040301;
            case cave_audit -> 26040401;
            case cave_reserve -> 26040501;
            default -> throw new IllegalArgumentException("Use a cave evaluation split");
        };
        Episode e = new Episode(split.seed(),split,lane);
        e.reset();
        var group = get(split.fold()).get(lane%FAMILIES);
        Layout l = group.get((lane/FAMILIES)%group.size());
        Guide g = e.guide;
        int end = g.last(), x = l.dx+256, z = l.dz+256, y = l.dy-64;
        System.out.printf(Locale.ROOT,"%s %d seed=%d start=%d,%d,%d goal=%d,%d,%d low=%d kit=%s sprint=%b%n",
                split,lane,firstSeed+l.world,(int)Math.floor(g.x(0))+x,(int)g.y(0)+y,(int)Math.floor(g.z(0))+z,
                (int)Math.floor(g.x(end))+x,(int)g.y(end)+y,(int)Math.floor(g.z(end))+z,(int)e.course.low+y,e.course.kit,
                e.body.canSprint());
    }

    public static void main(String[] args) {
        if (args.length>0) {
            if (args.length<2) throw new IllegalArgumentException("Specify a split and at least one lane");
            Course.Split split = Course.Split.valueOf(args[0]);
            for (int i=1; i<args.length; i++) locate(split,Integer.parseInt(args[i]));
            return;
        }
        for (var split:List.of(Course.Split.train,Course.Split.validation,Course.Split.test,
                Course.Split.cave_audit,Course.Split.cave_reserve)) {
            var groups=get(split);
            System.out.println(split+" cave paths checked: "+groups.stream().map(List::size).toList());
        }
    }
}
