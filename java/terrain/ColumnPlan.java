package horizon.terrain;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.fml.ModList;

/**
 * Reuse the horizontal half of a separable height field while descending
 * through its column. Java computes all leaf values, including the mod's.
 * No cache is shared across chunks, dimensions, or data-pack reloads.
 */
final class ColumnPlan extends BoundDensity {
    private final long[] keys = new long[16];
    private final double[] values = new double[16];
    private int valid, calls, lastY;
    private double gradient;

    ColumnPlan(Binary root, Cell owner) throws ReflectiveOperationException, Unsupported {
        super(root, owner);
        expect(root, "Ap2", "ADD");
        if (!horizontal(root.argument2(), 12)) throw new Unsupported();
        Terrain.columns.increment();
    }

    // This is an allowlist of pure operations, not a guess based on whether
    // two Y samples happen to agree. A new mod version must be reviewed.
    private static boolean horizontal(DensityFunction node, int depth) throws ReflectiveOperationException {
        if (depth <= 0) return false;
        if (type(node, "Constant")) return true;
        if (type(node, "MulOrAdd") || type(node, "Mapped") || type(node, "Clamp"))
            return horizontal(child(node, "input"), depth - 1);
        if (node instanceof Binary pair && type(node, "Ap2"))
            return horizontal(pair.argument1(), depth - 1) && horizontal(pair.argument2(), depth - 1);
        if (!node.getClass().getName().equals("dev.worldgen.lithostitched.impl.worldgen.densityfunction.AxisDensityFunction")
                || !ModList.get().getModContainerById("lithostitched")
                        .map(mod -> mod.getModInfo().getVersion().toString().equals("1.8.1")).orElse(false))
            return false;
        String axis = ((Enum<?>)field(node, "axis")).name();
        return axis.equals("X") || axis.equals("Z");
    }

    @Override
    public double compute(FunctionContext ctx) {
        // The separable leaves are pure during lattice sampling too. Still
        // use the original fillArray so all cursor increments are preserved.
        if (!Terrain.enabled || ctx != owner) return root.compute(ctx);
        int x = ctx.blockX(), z = ctx.blockZ();
        int i = (x & 3) * 4 + (z & 3);
        long key = ((long)x << 32) | (z & 0xffffffffL);
        if (valid == 0 || lastY != ctx.blockY()) {
            gradient = root.argument1().compute(ctx);
            lastY = ctx.blockY();
        }
        if ((valid & (1 << i)) == 0 || keys[i] != key) {
            values[i] = root.argument2().compute(ctx);
            keys[i] = key;
            valid |= 1 << i;
        }
        double result = gradient + values[i];
        if (Terrain.VERIFY || (calls++ & 255) == 0) {
            double expected = root.compute(ctx);
            if (Double.doubleToRawLongBits(result) != Double.doubleToRawLongBits(expected))
                Terrain.disable("column mismatch");
            return expected;
        }
        return result;
    }
}
