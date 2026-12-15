package horizon.terrain;

import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.world.level.levelgen.DensityFunction;

/** Share pure, unblended preliminary surface probes within one seeded router. */
public final class SurfaceMemo {
    public final SliceMemo slices = new SliceMemo();
    public interface Owner { SurfaceMemo horizon$surface(); }
    static final LongAdder hits = new LongAdder();
    private record Entry(long position, double height) {}
    private final AtomicReferenceArray<Entry> slots = new AtomicReferenceArray<>(65536);

    public double probe(long position, DensityFunction fn, DensityFunction.FunctionContext point) {
        int index = (int)((position ^ (position >>> 29)) * 0x9e3779b97f4a7c15L >>> 48);
        Entry entry = slots.get(index);
        if (entry != null && entry.position == position) {
            hits.increment();
            if (!Terrain.VERIFY && (index & 255) != 0) return entry.height;
            double actual = fn.compute(point);
            if (Double.doubleToRawLongBits(actual) != Double.doubleToRawLongBits(entry.height))
                Terrain.disable("preliminary surface mismatch");
            return actual;
        }
        double height = fn.compute(point);
        slots.set(index, new Entry(position, height));
        return height;
    }
}
