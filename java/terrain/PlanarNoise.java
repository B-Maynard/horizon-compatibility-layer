package horizon.terrain;

import java.util.concurrent.atomic.LongAdder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** One last sample of a Y-independent noise leaf, local to its NoiseChunk. */
public final class PlanarNoise implements DensityFunction {
    static final LongAdder checks = new LongAdder();
    private final DensityFunction source;
    private final BoundDensity.Cell owner;
    private int x, z, sign, hits;
    private boolean valid;
    private double value;

    private PlanarNoise(DensityFunction source, BoundDensity.Cell owner) {
        this.source = source;
        this.owner = owner;
    }

    public static DensityFunction bind(DensityFunction node, BoundDensity.Cell owner) {
        if (!BoundDensity.type(node, "Noise")) return node;
        try {
            double y = BoundDensity.number(node, "yScale");
            var holder = (NoiseHolder) BoundDensity.field(node, "noise");
            var noise = holder.noise();
            if (noise == null || noise.getClass() != NormalNoise.class) return node;
            if (y == 0.) return new PlanarNoise(node, owner);
            if (!Terrain.VERIFY) {
                var plan = NoiseMemo.bind(noise);
                if (plan != null) return new VolumeNoise(node, owner, noise, plan,
                        BoundDensity.number(node, "xzScale"), y);
            }
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            // Leave unfamiliar implementations alone.
        }
        return node;
    }

    @Override public double compute(FunctionContext ctx) {
        if (ctx != owner || !Terrain.enabled) return source.compute(ctx);
        // A zero scale produces opposite signed zeros on either side of Y=0.
        int px = ctx.blockX(), pz = ctx.blockZ(), sy = ctx.blockY() >>> 31;
        if (!valid || px != x || pz != z || sign != sy) {
            double sample = source.compute(ctx);
            x = px;
            z = pz;
            sign = sy;
            valid = true;
            return value = sample;
        }
        if (!Terrain.VERIFY && (hits++ & 255) != 0) return value;
        double expected = source.compute(ctx);
        checks.increment();
        if (Double.doubleToRawLongBits(value) != Double.doubleToRawLongBits(expected))
            Terrain.disable("planar noise mismatch");
        return expected;
    }

    @Override public void fillArray(double[] out, ContextProvider ctx) { ctx.fillAllDirectly(out, this); }
    @Override public DensityFunction mapAll(Visitor visitor) { return source.mapAll(visitor); }
    @Override public double minValue() { return source.minValue(); }
    @Override public double maxValue() { return source.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return source.codec(); }
}
