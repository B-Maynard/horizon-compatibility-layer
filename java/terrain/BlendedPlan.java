package horizon.terrain;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.*;

/** Snapshot the game's seeded BlendedNoise once. Each bound wrapper has
 * its own comparison schedule; only the immutable octave data is shared. */
public final class BlendedPlan implements DensityFunction.SimpleFunction {
    static final LongAdder checks = new LongAdder();
    private record Snapshot(BlendedNoise source, MemorySegment data) {}
    private static volatile Snapshot last;
    private final Snapshot snapshot;
    private int calls;

    private BlendedPlan(Snapshot snapshot) { this.snapshot = snapshot; }

    public static DensityFunction bind(BlendedNoise noise) {
        if (noise.getClass() != BlendedNoise.class) return noise;
        var known = last;
        if (known != null && known.source == noise) return new BlendedPlan(known);
        try {
            double[] data = new double[5 + 40 * 38];
            int at = 0;
            for (String field : new String[]{"xzMultiplier", "yMultiplier", "xzFactor", "yFactor", "smearScaleMultiplier"}) {
                double scale = (double)BoundDensity.field(noise, field);
                if (!(scale >= 0.1 && scale <= 65536.)) return noise;
                data[at++] = scale;
            }
            for (String field : new String[]{"mainNoise", "minLimitNoise", "maxLimitNoise"}) {
                var bank = (PerlinNoise)BoundDensity.field(noise, field);
                int size = field.equals("mainNoise") ? 8 : 16;
                if (bank.getClass() != PerlinNoise.class
                        || ((ImprovedNoise[])BoundDensity.field(bank, "noiseLevels")).length != size) return noise;
                for (int i = 0; i < size; i++) {
                    var octave = bank.getOctaveNoise(i);
                    if (octave == null || octave.getClass() != ImprovedNoise.class) return noise;
                    data[at++] = Math.scalb(1., -i);
                    data[at++] = 1.;
                    data[at++] = Math.scalb(1., i);
                    if (!NormalPlan.packOctave(octave, data, at)) return noise;
                    at += 35;
                }
            }
            var packed = new Snapshot(noise, MemorySegment.ofArray(data));
            last = packed;
            return new BlendedPlan(packed);
        } catch (ReflectiveOperationException | RuntimeException incompatible) {
            return noise;
        }
    }

    @Override public double compute(FunctionContext point) {
        if (!Terrain.enabled) return snapshot.source.compute(point);
        double result = Terrain.blended(snapshot.data, point.blockX(), point.blockY(), point.blockZ());
        if (!Terrain.VERIFY && (calls++ & 255) != 0 && Double.isFinite(result)) return result;
        double expected = snapshot.source.compute(point);
        checks.increment();
        if (Double.doubleToRawLongBits(result) != Double.doubleToRawLongBits(expected))
            Terrain.disable("blended noise mismatch");
        return expected;
    }

    @Override public double minValue() { return snapshot.source.minValue(); }
    @Override public double maxValue() { return snapshot.source.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return snapshot.source.codec(); }
    @Override public DensityFunction mapAll(Visitor visitor) { return snapshot.source.mapAll(visitor); }
}
