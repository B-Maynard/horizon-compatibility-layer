package horizon.terrain;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.world.level.levelgen.synth.*;

/** Snapshot only the two vanilla Perlin banks, never an arbitrary density function. */
final class NormalPlan {
    static final LongAdder checks = new LongAdder();
    static final LongAdder volumeChecks = new LongAdder();
    private final boolean volume;
    private final MemorySegment levels;
    private final double factor;
    private int calls;

    private NormalPlan(double[] data, double factor) {
        volume = false;
        levels = MemorySegment.ofArray(data);
        this.factor = factor;
    }

    // Only the immutable octave data is shared. Each bound node has
    // its own verification cursor even if a task changes workers.
    private NormalPlan(NormalPlan other) {
        volume = true;
        levels = other.levels;
        factor = other.factor;
    }

    NormalPlan fork() { return new NormalPlan(this); }

    private static Object field(Object node, String name) throws ReflectiveOperationException {
        var field = node.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(node);
    }

    static NormalPlan bind(NormalNoise noise) {
        if (noise.getClass() != NormalNoise.class) return null;
        try {
            var first = (PerlinNoise)field(noise, "first");
            var second = (PerlinNoise)field(noise, "second");
            double factor = (double)field(noise, "valueFactor");
            if (first.getClass() != PerlinNoise.class || second.getClass() != PerlinNoise.class
                    || !Double.isFinite(factor)) return null;
            var a = (ImprovedNoise[])field(first, "noiseLevels");
            var b = (ImprovedNoise[])field(second, "noiseLevels");
            if (a.length != b.length || a.length > 32) return null;
            int count = 0;
            for (int i = 0; i < a.length; i++) {
                if ((a[i] == null) != (b[i] == null)) return null;
                if (a[i] != null) count++;
            }
            if (count == 0) return null;
            double[] data = new double[2 * count * 38];
            if (!pack(first, a, data, 0) || !pack(second, b, data, count * 38)) return null;
            return new NormalPlan(data, factor);
        } catch (ReflectiveOperationException | RuntimeException incompatible) {
            return null;
        }
    }

    // The 256 permutation bytes are opaque. Copy bytes, not floating-point
    // values: a permutation can contain any NaN payload.
    private static boolean pack(PerlinNoise bank, ImprovedNoise[] octaves, double[] data, int at)
            throws ReflectiveOperationException {
        double frequency = (double)field(bank, "lowestFreqInputFactor");
        double weight = (double)field(bank, "lowestFreqValueFactor");
        var amplitudes = (DoubleList)field(bank, "amplitudes");
        for (int i = 0; i < octaves.length; i++, frequency *= 2., weight /= 2.) {
            var level = octaves[i];
            if (level == null) continue;
            if (!(frequency > 0 && frequency <= 65536.)
                    || !Double.isFinite(weight) || !Double.isFinite(amplitudes.getDouble(i))) return false;
            data[at++] = frequency;
            data[at++] = amplitudes.getDouble(i);
            data[at++] = weight;
            if (!packOctave(level, data, at)) return false;
            at += 35;
        }
        return true;
    }

    static boolean packOctave(ImprovedNoise level, double[] data, int at) throws ReflectiveOperationException {
        byte[] table = (byte[])field(level, "p");
        if (table.length != 256) return false;
        data[at++] = level.xo;
        data[at++] = level.yo;
        data[at++] = level.zo;
        MemorySegment.copy(MemorySegment.ofArray(table), 0, MemorySegment.ofArray(data), at * 8L, 256);
        return true;
    }

    double sample(NormalNoise noise, double x, double y, double z) {
        if (!(Math.abs(x) < 1e10 && Math.abs(y) < 1e10 && Math.abs(z) < 1e10))
            return noise.getValue(x, y, z);
        double result = Terrain.normal(levels, x, y, z) * factor;
        if (!Terrain.VERIFY && (calls++ & 255) != 0 && Double.isFinite(result)) return result;
        double value = noise.getValue(x, y, z);
        checks.increment();
        if (volume) volumeChecks.increment();
        if (Double.doubleToRawLongBits(result) != Double.doubleToRawLongBits(value))
            Terrain.disable("normal noise mismatch");
        return value;
    }
}
