package horizon.terrain;

import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.Holder;
import net.minecraft.util.CubicSpline;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.fml.ModList;

/** Immutable samples on the 4-block lattice. Owned by one RandomState. */
public final class SliceMemo {
    public interface Key {
        void horizon$source(Object marker);
        Object horizon$source();
    }

    public record Column(int x, int z, double[] samples, long steps, int y, int offset, int index) {}
    static final LongAdder hits = new LongAdder(), verified = new LongAdder();
    private final AtomicReferenceArray<Column> cache = new AtomicReferenceArray<>(8192);
    // Sample per seeded router, not per short-lived NoiseChunk. A structure
    // probe can have just one hit; resetting on each probe re-ran all of them.
    private final AtomicInteger checks = new AtomicInteger();
    public boolean shouldCheck() {
        return Terrain.VERIFY || (checks.getAndIncrement() & 31) == 0;
    }

    private Object[] roots;
    private int min, height, length;
    private boolean allowed;

    // Only accept exactly the same seeded expressions, in the same order.
    // Structural equality is insufficient: two dimensions may use different
    // samplers even when the data pack is identical.
    public synchronized boolean matches(List<?> interpolators, int minY, int step, int size) {
        int count = interpolators.size();
        if (count == 0 || size < 2 || size > 128 || count > 2048 / size) return false;
        if (roots == null) {
            min = minY;
            height = step;
            length = size;
            roots = new Object[count];
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            try {
                for (int i = 0; i < count; i++) {
                    if (!(interpolators.get(i) instanceof Key key)) return false;
                    Object marker = key.horizon$source();
                    if (marker == null || !marker.getClass().getName().equals(BoundDensity.PREFIX + "DensityFunctions$Marker")
                            || !((Enum<?>)BoundDensity.field(marker, "type")).name().equals("Interpolated")
                            || !pure(BoundDensity.field(marker, "wrapped"), visited)) return false;
                    roots[i] = marker;
                }
                allowed = true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return false;
            }
        }
        if (!allowed || min != minY || height != step || length != size || roots.length != count) return false;
        for (int i = 0; i < count; i++)
            if (!(interpolators.get(i) instanceof Key key) || roots[i] != key.horizon$source()) return false;
        return true;
    }

    // An expression depending on local structures, blending, an unknown
    // function or another interpolator must not cross a chunk boundary.
    private static boolean pure(Object node, Set<Object> visited) throws ReflectiveOperationException {
        if (!visited.add(node)) return true;
        String name = node.getClass().getName();
        if (name.equals(BoundDensity.PREFIX + "synth.BlendedNoise")) return true;
        if (name.equals("dev.worldgen.lithostitched.impl.worldgen.densityfunction.AxisDensityFunction"))
            return ModList.get().getModContainerById("lithostitched")
                    .map(mod -> mod.getModInfo().getVersion().toString().equals("1.8.1")).orElse(false);
        if (node instanceof Holder<?> holder) return pure(holder.value(), visited);
        if (node instanceof List<?> list) {
            for (Object item : list) if (!pure(item, visited)) return false;
            return true;
        }
        if (name.startsWith(BoundDensity.PREFIX + "DensityFunctions$")) {
            switch (node.getClass().getSimpleName()) {
                case "Marker" -> {
                    String type = ((Enum<?>)BoundDensity.field(node, "type")).name();
                    if (!type.equals("Cache2D") && !type.equals("CacheOnce") && !type.equals("FlatCache")) return false;
                }
                case "Constant", "Noise", "ShiftedNoise", "Shift", "ShiftA", "ShiftB",
                     "Spline", "Coordinate", "Ap2", "MulOrAdd", "Mapped", "Clamp", "RangeChoice",
                     "YClampedGradient", "WeirdScaledSampler", "HolderHolder", "BlendAlpha", "BlendOffset", "BlendDensity" -> {}
                default -> { return false; }
            }
        } else if (!name.equals("net.minecraft.util.CubicSpline$Multipoint")
                   && !name.equals("net.minecraft.util.CubicSpline$Constant")) {
            return false;
        }
        for (var field : node.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
            field.setAccessible(true);
            Object child = field.get(node);
            if (child instanceof DensityFunction || child instanceof Holder<?> || child instanceof CubicSpline<?,?>
                    || child instanceof List<?> || field.getName().equals("coordinate")) {
                if (!pure(child, visited)) return false;
            }
        }
        return true;
    }

    private int slot(int x, int z) {
        long key = ((long)x << 32) ^ (z & 0xffffffffL);
        return (int)((key ^ (key >>> 29)) * 0x9e3779b97f4a7c15L >>> 51);
    }

    public Column get(int x, int z) {
        var value = cache.get(slot(x, z));
        if (value == null || value.x != x || value.z != z) return null;
        hits.increment();
        return value;
    }

    public void put(Column column) {
        cache.set(slot(column.x, column.z), column);
    }

    public void compare(Column known, Column actual) {
        verified.increment();
        if (known.steps != actual.steps || known.index != actual.index || known.y != actual.y
                || known.offset != actual.offset || !Arrays.equals(known.samples, actual.samples))
            Terrain.disable("density lattice mismatch");
    }
}
