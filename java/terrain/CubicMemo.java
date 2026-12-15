package horizon.terrain;

import java.util.concurrent.atomic.LongAdder;
import net.neoforged.fml.ModList;

/** A worker owns four X-interpolated rows per octave. No mod or level references. */
public final class CubicMemo {
    public static final boolean SUPPORTED = ModList.get().getModContainerById("yungsapi")
            .map(mod -> mod.getModInfo().getVersion().toString().equals("26.1.2-NeoForge-6.1.3")).orElse(false);
    private static final ThreadLocal<CubicMemo[]> TABLE = ThreadLocal.withInitial(() -> new CubicMemo[32]);
    public static final LongAdder checked = new LongAdder();
    public final float[] plane = new float[16];
    public final int[] rows = new int[4];
    public int valid, calls;
    private int seed, x, z;

    public static CubicMemo get(int seed, float x, int z) {
        int slot = seed & 31;
        var table = TABLE.get();
        var entry = table[slot];
        if (entry == null) table[slot] = entry = new CubicMemo();
        int bits = Float.floatToRawIntBits(x);
        if (entry.seed != seed || entry.x != bits || entry.z != z) {
            entry.seed = seed;
            entry.x = bits;
            entry.z = z;
            entry.valid = 0;
        }
        return entry;
    }
}
