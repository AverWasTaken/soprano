package adris.altoclef.ui.gui.kit;

// the radial wheel's geometry with nothing attached: which slice a pointer is over, where a slice points, which digit
// picks which slice. eight equal slices, slice 0 centred on twelve o'clock and the rest going clockwise, so 2 is three
// o'clock and 6 is nine. screen y grows downward, which is what makes atan2's angles run clockwise here
public final class WheelMath {

    public static final int SLICES = 8;
    public static final double SLICE_DEG = 360.0 / SLICES;

    // design px at scale 1. the dead zone is a touch smaller than the hub so the hub's own edge already counts as a pick
    public static final float OUTER = 148f;
    public static final float INNER = 58f;
    public static final float HUB = 52f;
    public static final float DEAD_ZONE = 46f;
    public static final float HOVER_PUSH = 7f;
    public static final double GAP_DEG = 2.5;

    private WheelMath() {
    }

    // -1 inside the dead zone (or on no number at all), else the slice the pointer is pointing at, however far out
    public static int sliceAt(double dx, double dy, double deadZone) {
        if (Double.isNaN(dx) || Double.isNaN(dy)) {
            return -1;
        }
        if (dx * dx + dy * dy <= deadZone * deadZone) {
            return -1;
        }
        // 0 degrees is twelve o'clock, growing clockwise on screen
        double deg = Math.toDegrees(Math.atan2(dx, -dy));
        // shift by half a slice so slice 0 covers -22.5 .. 22.5
        double shifted = deg + SLICE_DEG / 2;
        shifted -= Math.floor(shifted / 360.0) * 360.0;
        int i = (int) Math.floor(shifted / SLICE_DEG);
        return Math.max(0, Math.min(SLICES - 1, i));
    }

    // the direction a slice points, as a screen angle in radians: 0 is three o'clock, growing clockwise (y down).
    // slice 0 is -pi/2, straight up
    public static double bisector(int slice) {
        return Math.toRadians(-90.0 + slice * SLICE_DEG);
    }

    public static float dirX(int slice) {
        return (float) Math.cos(bisector(slice));
    }

    public static float dirY(int slice) {
        return (float) Math.sin(bisector(slice));
    }

    // the number row and the keypad, 1..8 to slices 0..7. glfw key codes, which is what the kit speaks. -1 for the rest
    public static int hotkeySlice(int kitKey) {
        if (kitKey >= 49 && kitKey <= 56) {
            return kitKey - 49;
        }
        if (kitKey >= 321 && kitKey <= 328) {
            return kitKey - 321;
        }
        return -1;
    }

    // 0..1 to 0..1, eased out, for the open animation and the hover push
    public static float easeOut(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }
}
