package horizon.terrain;

import java.util.concurrent.atomic.LongAdder;
import java.util.IdentityHashMap;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Per-worker direct-mapped cache for immutable vanilla samplers, not density graphs. */
public final class NoiseMemo {
    private static final int SIZE = 1 << 15;
    private static final ThreadLocal<NoiseMemo> LOCAL = ThreadLocal.withInitial(NoiseMemo::new);
    static final LongAdder hits = new LongAdder(), misses = new LongAdder();
    private final NormalNoise[] samplers = new NormalNoise[SIZE];
    // Keep the full coordinate key and result together. Four independent
    // large arrays caused four unrelated cache-line reads per probe.
    private final long[] entries = new long[SIZE * 4];
    private int checks, fills;
    private final IdentityHashMap<NormalNoise, NormalPlan> plans = new IdentityHashMap<>();

    public static double sample(NormalNoise noise, double x, double y, double z) {
        if (!Terrain.enabled || noise.getClass() != NormalNoise.class) return noise.getValue(x, y, z);
        return LOCAL.get().lookup(noise, x, y, z);
    }

    private double lookup(NormalNoise noise, double x, double y, double z) {
        long a = Double.doubleToRawLongBits(x);
        long b = Double.doubleToRawLongBits(y);
        long c = Double.doubleToRawLongBits(z);
        long h = ((a ^ (a >>> 32)) * 31 + (b ^ (b >>> 32))) * 31 + (c ^ (c >>> 32));
        int slot = (int)((h + System.identityHashCode(noise)) * 0x9e3779b97f4a7c15L >>> 49);
        int at = slot << 2;
        if (samplers[slot] == noise && entries[at] == a && entries[at + 1] == b && entries[at + 2] == c) {
            if ((++checks & 4095) == 0) hits.add(4096);
            double cached = Double.longBitsToDouble(entries[at + 3]);
            if (!Terrain.VERIFY && ((checks - 1) & 255) != 0) return cached;
            double expected = noise.getValue(x, y, z);
            if (Double.doubleToRawLongBits(cached) != Double.doubleToRawLongBits(expected))
                Terrain.disable("noise cache mismatch");
            return expected;
        }
        if ((++fills & 4095) == 0) misses.add(4096);
        NormalPlan plan = plan(noise);
        double computed = plan == null ? noise.getValue(x, y, z) : plan.sample(noise, x, y, z);
        samplers[slot] = noise;
        entries[at] = a;
        entries[at + 1] = b;
        entries[at + 2] = c;
        entries[at + 3] = Double.doubleToRawLongBits(computed);
        return computed;
    }

    private NormalPlan plan(NormalNoise noise) {
        NormalPlan plan = plans.get(noise);
        if (plan == null && !plans.containsKey(noise)) {
            if (plans.size() >= 256) plans.clear();
            plans.put(noise, plan = NormalPlan.bind(noise));
        }
        return plan;
    }

    static NormalPlan bind(NormalNoise noise) {
        var plan = LOCAL.get().plan(noise);
        return plan == null ? null : plan.fork();
    }
}
