package horizon.terrain;

import java.util.Arrays;
import net.minecraft.util.CubicSpline;
import net.minecraft.world.level.levelgen.*;

/** Fuse a residual interpolator, a flat-ended spline and a column cap.
 * Nested spline values are arbitrary: we never evaluate them natively. */
final class TailPlan extends BoundDensity {
    private final CavePlan cave;
    private final ColumnPlan coordinate, cap;
    private final CavePlan.Corners residual;
    private final double[] inputs = new double[64], scratch;
    private final Terrain.Buffers buffers;
    private int calls, lastX, lastZ;
    private boolean cached;

    TailPlan(Binary root, Cell owner, int n) throws ReflectiveOperationException, Unsupported {
        super(root, owner);
        expect(root, "Ap2", "MIN");
        expect(root.argument1(), "Ap2", "ADD");
        var add = (Binary)root.argument1();
        if (!(add.argument1() instanceof CavePlan base) || base.owner != owner
                || !(root.argument2() instanceof ColumnPlan limit) || limit.owner != owner)
            throw new Unsupported();
        cave = base;
        cap = limit;
        expect(add.argument2(), "Ap2", "ADD");
        var layers = (Binary)add.argument2();
        expect(layers.argument1(), "Ap2", "MIN");
        var first = (Binary)layers.argument1();
        expect(first.argument1(), "Constant", null);
        if (!(first.argument2() instanceof CavePlan.Corners corners) || corners.horizon$owner() != owner)
            throw new Unsupported();
        residual = corners;
        var mul = layers.argument2();
        expect(mul, "MulOrAdd", "MUL");
        var input = child(mul, "input");
        expect(input, "Ap2", "MIN");
        var second = (Binary)input;
        expect(second.argument1(), "Constant", null);
        if (!(second.argument2() instanceof DensityFunctions.Spline spline)
                || !(spline.spline() instanceof CubicSpline.Multipoint<?, ?> points)
                || !(points.coordinate() instanceof DensityFunctions.Spline.Coordinate axis)
                || !(axis.function().value() instanceof ColumnPlan field) || field.owner != owner
                || !(points.values().getFirst() instanceof CubicSpline.Constant<?, ?> low)
                || !(points.values().getLast() instanceof CubicSpline.Constant<?, ?> high))
            throw new Unsupported();
        coordinate = field;
        int end = points.locations().length - 1;
        if (end < 1 || points.derivatives()[0] != 0 || points.derivatives()[end] != 0)
            throw new Unsupported();
        inputs[8] = number(first.argument1(), "value");
        inputs[9] = number(mul, "argument");
        inputs[10] = number(second.argument1(), "value");
        // Both inner MINs visit every index, so the final cursor is always n-1.
        if (inputs[8] < first.argument2().minValue() || inputs[10] < spline.minValue())
            throw new Unsupported();
        inputs[11] = points.locations()[0];
        inputs[12] = points.locations()[end];
        inputs[13] = low.value();
        inputs[14] = high.value();
        inputs[15] = cap.minValue();
        scratch = new double[n];
        buffers = new Terrain.Buffers(inputs, scratch);
    }

    private void prepare(ContextProvider ctx) {
        residual.horizon$copy(inputs, 0);
        var start = ctx.forIndex(0);
        if (!cached || lastX != start.blockX() || lastZ != start.blockZ()) {
            lastX = start.blockX();
            lastZ = start.blockZ();
            for (int i = 0; i < 16; i++) {
                var point = ctx.forIndex(i);
                inputs[24+i] = coordinate.root.argument2().compute(point);
                inputs[48+i] = cap.root.argument2().compute(point);
            }
            cached = true;
        }
        for (int row = 0; row < scratch.length / 16; row++) {
            var point = ctx.forIndex(row * 16);
            inputs[16+row] = coordinate.root.argument1().compute(point);
            inputs[40+row] = cap.root.argument1().compute(point);
        }
    }

    @Override public void fillArray(double[] out, ContextProvider ctx) {
        if (!Terrain.enabled || owner != ctx || !owner.horizon$filling() || scratch.length != out.length) {
            root.fillArray(out, ctx);
            return;
        }
        prepare(ctx);
        cave.fillArray(scratch, ctx);
        if (!Terrain.enabled || buffers.applySurface() != 0) {
            root.fillArray(out, ctx);
            return;
        }
        Terrain.tails.increment();
        if (Terrain.VERIFY || (calls++ & 255) == 0) {
            root.fillArray(out, ctx);
            int mismatch = Arrays.mismatch(out, scratch);
            if (mismatch != -1 || owner.horizon$index() != out.length - 1)
                Terrain.disable("tail mismatch " + mismatch + ", cursor " + owner.horizon$index());
            return;
        }
        owner.horizon$finish(out.length - 1, out.length);
        System.arraycopy(scratch, 0, out, 0, out.length);
    }
}
