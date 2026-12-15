package horizon.terrain;

import java.util.*;
import java.util.concurrent.atomic.LongAdder;

/** Separate the block cursor from interpolators already consumed during cell filling. */
public final class Interpolation {
    public interface Owner { Interpolation horizon$cursor(); }
    public interface Sample { double horizon$evaluate(double y, double x, double z); }
    static final LongAdder verified = new LongAdder();
    private double y, x, z;
    private int rows;
    private boolean active, checking;

    public Iterator<?> y(List<?> list, double delta) {
        active = Terrain.enabled && !list.isEmpty() && list.getFirst() instanceof Sample;
        checking = Terrain.VERIFY || (rows++ & 255) == 0;
        y = delta;
        return iterator(list);
    }

    public Iterator<?> x(List<?> list, double delta) {
        x = delta;
        return iterator(list);
    }

    public Iterator<?> z(List<?> list, double delta) {
        z = delta;
        return iterator(list);
    }

    private Iterator<?> iterator(List<?> list) {
        return active && !checking ? Collections.emptyIterator() : list.iterator();
    }

    public double read(Sample sample, double original) {
        if (!active) return original;
        double result = sample.horizon$evaluate(y, x, z);
        if (!checking) return result;
        verified.increment();
        if (Double.doubleToRawLongBits(result) != Double.doubleToRawLongBits(original))
            Terrain.disable("interpolation mismatch");
        return original;
    }
}
