package horizon.terrain;

import java.util.Arrays;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;

/** One immutable expression shape, bound to one NoiseChunk and its own mutable corners. */
public final class CavePlan extends BoundDensity {
    public interface Corners {
        NoiseChunk horizon$owner();
        void horizon$copy(double[] values, int offset);
    }
    private final Corners[] sources = new Corners[5];
    private final double[] input = new double[51], scratch;
    private final Terrain.Buffers buffers;
    private int calls;

    private void bind(int slot, DensityFunction node) throws Unsupported {
        if (!(node instanceof Corners corners) || corners.horizon$owner() != owner
                || !node.getClass().getName().equals(PREFIX + "NoiseChunk$NoiseInterpolator"))
            throw new Unsupported();
        sources[slot] = corners;
    }

    CavePlan(Binary root, Cell owner, int n) throws ReflectiveOperationException, Unsupported {
        super(root, owner);
        expect(root, "Ap2", "MIN");
        var left = child(root, "argument1");
        expect(left, "Mapped", "SQUEEZE");
        var scale = child(left, "input");
        expect(scale, "MulOrAdd", "MUL");
        bind(0, child(scale, "input"));
        input[40] = number(scale, "argument");

        var right = child(root, "argument2");
        var choice = right;
        // A data pack can bias and scale the cave density. Do not simplify
        // these away, even for an identity scale: rounding affects terrain.
        if (type(right, "MulOrAdd")) {
            expect(right, "MulOrAdd", "ADD");
            var mul = child(right, "input");
            expect(mul, "MulOrAdd", "MUL");
            var add = child(mul, "input");
            expect(add, "MulOrAdd", "ADD");
            input[47] = 1;
            input[48] = number(add, "argument");
            input[49] = number(mul, "argument");
            input[50] = number(right, "argument");
            choice = child(add, "input");
        }
        expect(choice, "RangeChoice", null);
        bind(1, child(choice, "input"));
        input[41] = number(choice, "minInclusive");
        input[42] = number(choice, "maxExclusive");
        var inside = child(choice, "whenInRange");
        expect(inside, "Constant", null);
        input[43] = number(inside, "value");
        var outside = child(choice, "whenOutOfRange");
        expect(outside, "Ap2", "ADD");
        bind(2, child(outside, "argument1"));
        var ridge = child(outside, "argument2");
        expect(ridge, "MulOrAdd", "MUL");
        input[44] = number(ridge, "argument");
        var max = child(ridge, "input");
        expect(max, "Ap2", "MAX");
        var a = child(max, "argument1");
        var b = child(max, "argument2");
        expect(a, "Mapped", "ABS");
        expect(b, "Mapped", "ABS");
        bind(3, child(a, "input"));
        bind(4, child(b, "input"));
        input[45] = b.maxValue();
        input[46] = right.minValue();
        scratch = new double[n];
        buffers = new Terrain.Buffers(input, scratch);
    }

    @Override
    public void fillArray(double[] out, ContextProvider context) {
        if (!Terrain.enabled || context != owner || !owner.horizon$filling() || out.length != scratch.length) {
            root.fillArray(out, context);
            return;
        }
        long start = Terrain.VERIFY ? System.nanoTime() : 0;
        for (int i = 0; i < sources.length; i++) sources[i].horizon$copy(input, 8 * i);
        int last = buffers.fill();
        if (last < 0 || last > out.length) {
            root.fillArray(out, context);
            return;
        }
        if (Terrain.VERIFY || (calls++ & 255) == 0) {
            long mid = Terrain.VERIFY ? System.nanoTime() : 0;
            root.fillArray(out, context);
            if (Terrain.VERIFY) {
                Terrain.javaNanos.add(System.nanoTime() - mid);
                Terrain.rustNanos.add(mid - start);
            }
            Terrain.checked.increment();
            int mismatch = Arrays.mismatch(out, scratch);
            if (mismatch != -1 || owner.horizon$index() != last)
                Terrain.disable("density mismatch at index " + mismatch + ", cursor "
                        + owner.horizon$index() + " vs " + last);
            return; // Original Java result is authoritative for this call.
        }
        owner.horizon$finish(last, out.length);
        System.arraycopy(scratch, 0, out, 0, out.length);
        Terrain.used.increment();
    }
}
