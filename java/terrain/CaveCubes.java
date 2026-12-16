package horizon.terrain;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.neoforged.fml.ModList;

/** Better Caves 4.1.2 builds a local table for every 4x4 area, then
 * selects only a subset of its carvers. Sample each selected cube once,
 * retaining the original mutable array until the area is finished. */
public final class CaveCubes extends HashMap<Object, Object> {
    public interface Generator {
        double[][] horizon$column(int x, int z, int bottom, int top);
        double[][][][] interpolateNoiseCube(BlockPos from, BlockPos to, int bottom, int top);
    }

    public static final boolean SUPPORTED = ModList.get().getModContainerById("bettercaves")
            .map(mod -> mod.getModInfo().getVersion().toString().equals("26.1.2-NeoForge-4.1.2"))
            .orElse(false);
    static final LongAdder deferred = new LongAdder(), sampled = new LongAdder();

    static final LongAdder checks = new LongAdder();
    private static final AtomicInteger calls = new AtomicInteger();

    // Avoid allocating thousands of zeroed rows for the four corners,
    // which are immediately replaced by the mod's own column arrays.
    private static double[][] mix(double[][] a, double[][] b, int i) {
        double left = (3 - i) / 3f, right = i / 3f;
        var out = new double[a.length][];
        for (int y = 0; y < out.length; y++) {
            var start = a[y];
            var end = b[y];
            var row = out[y] = new double[start.length];
            for (int k = 0; k < row.length; k++) row[k] = start[k] * left + end[k] * right;
        }
        return out;
    }

    private record Request(Generator generator, BlockPos from, BlockPos to, int bottom, int top) {
        double[][][][] generate() {
            int x = from.getX(), z = from.getZ();
            if (!Terrain.enabled || !CubicMemo.SUPPORTED || to.getX() != x + 3 || to.getZ() != z + 3
                    || !generator.getClass().getName().equals("com.yungnickyoung.minecraft.bettercaves.noise.NoiseGen"))
                return generator.interpolateNoiseCube(from, to, bottom, top);
            var cube = new double[4][4][][];
            cube[0][0] = generator.horizon$column(x, z, bottom, top);
            cube[0][3] = generator.horizon$column(x, z + 3, bottom, top);
            cube[3][0] = generator.horizon$column(x + 3, z, bottom, top);
            cube[3][3] = generator.horizon$column(x + 3, z + 3, bottom, top);
            for (int i = 1; i <= 2; i++) {
                cube[i][0] = mix(cube[0][0], cube[3][0], i);
                cube[i][3] = mix(cube[0][3], cube[3][3], i);
            }
            for (var line : cube) {
                line[1] = mix(line[0], line[3], 1);
                line[2] = mix(line[0], line[3], 2);
            }
            if (!Terrain.VERIFY && (calls.getAndIncrement() & 255) != 0) return cube;
            var actual = generator.interpolateNoiseCube(from, to, bottom, top);
            checks.increment();
            if (!Arrays.deepEquals(cube, actual)) Terrain.disable("cave cube mismatch");
            return actual;
        }
    }

    // The call site stores the returned double[][][][] directly into its
    // new local HashMap. Bridge just those two instructions. No map, array,
    // generator or world survives in the worker after put().
    private static final ThreadLocal<Request> pending = new ThreadLocal<>();

    public static double[][][][] defer(Generator generator, BlockPos from, BlockPos to, int bottom, int top) {
        if (!Terrain.enabled || !SUPPORTED || from.getClass() != BlockPos.class || to.getClass() != BlockPos.class)
            return generator.interpolateNoiseCube(from, to, bottom, top);
        pending.set(new Request(generator, from, to, bottom, top));
        return null;
    }

    @Override public Object put(Object key, Object value) {
        if (value != null) return super.put(key, value);
        var request = Objects.requireNonNull(pending.get());
        pending.remove();
        deferred.increment();
        return super.put(key, Terrain.VERIFY ? request.generate() : request);
    }

    @Override public Object get(Object key) {
        var value = super.get(key);
        if (value instanceof Request request) {
            sampled.increment();
            value = request.generate();
            super.put(key, value);
        }
        return value;
    }
}
