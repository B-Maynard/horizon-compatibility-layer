package horizon.terrain;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** XYZ lattice samples rarely repeat. Bind the seeded Perlin banks once
 * instead of probing a worker's horizontal-noise cache on every sample. */
record VolumeNoise(DensityFunction source, BoundDensity.Cell owner,
                   NormalNoise noise, NormalPlan plan, double xz, double y) implements DensityFunction {
    @Override public double compute(FunctionContext ctx) {
        if (ctx != owner || !Terrain.enabled) return source.compute(ctx);
        return plan.sample(noise, ctx.blockX() * xz, ctx.blockY() * y,
                ctx.blockZ() * xz);
    }

    @Override public void fillArray(double[] out, ContextProvider ctx) { ctx.fillAllDirectly(out, this); }
    @Override public DensityFunction mapAll(Visitor visitor) { return source.mapAll(visitor); }
    @Override public double minValue() { return source.minValue(); }
    @Override public double maxValue() { return source.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return source.codec(); }
}
