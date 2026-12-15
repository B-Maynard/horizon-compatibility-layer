package horizon.terrain;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/** Only wrap recognized local expressions, not persistent data-pack definitions. */
public abstract class BoundDensity implements DensityFunction {
    public interface Binary extends DensityFunction {
        DensityFunction argument1();
        DensityFunction argument2();
    }

    public interface Cell {
        boolean horizon$filling();
        int horizon$index();
        void horizon$finish(int last, int n);
    }

    final Binary root;
    final Cell owner;

    BoundDensity(Binary root, Cell owner) {
        this.root = root;
        this.owner = owner;
    }

    @Override public double compute(FunctionContext ctx) { return root.compute(ctx); }
    @Override public void fillArray(double[] out, ContextProvider ctx) { root.fillArray(out, ctx); }
    @Override public DensityFunction mapAll(Visitor visitor) { return root.mapAll(visitor); }
    @Override public double minValue() { return root.minValue(); }
    @Override public double maxValue() { return root.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return root.codec(); }

    public static DensityFunction match(Binary node, Cell owner, int n) {
        try {
            if (type(node.argument1(), "Mapped")) return new CavePlan(node, owner, n);
            if (node.argument2() instanceof ColumnPlan && node.argument1() instanceof Binary)
                return new TailPlan(node, owner, n);
            if (type(node.argument1(), "YClampedGradient") && type(node.argument2(), "MulOrAdd"))
                return new ColumnPlan(node, owner);
            return null;
        } catch (Unsupported unsupported) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Terrain.disable(e.toString());
            return null;
        }
    }

    static final String PREFIX = "net.minecraft.world.level.levelgen.";
    static final class Unsupported extends Exception {}

    // Most vanilla density records are package-private. Inspect only their
    // known fields when binding a new chunk. Never call unknown mod nodes.
    static Object field(Object node, String key) throws ReflectiveOperationException {
        var field = node.getClass().getDeclaredField(key);
        field.setAccessible(true);
        return field.get(node);
    }

    static DensityFunction child(DensityFunction node, String key) throws ReflectiveOperationException {
        return (DensityFunction)field(node, key);
    }

    static double number(DensityFunction node, String key) throws ReflectiveOperationException {
        return (double)field(node, key);
    }

    static boolean type(DensityFunction node, String kind) {
        return node.getClass().getName().equals(PREFIX + "DensityFunctions$" + kind);
    }

    static void expect(DensityFunction node, String kind, String op)
            throws ReflectiveOperationException, Unsupported {
        if (!type(node, kind)) throw new Unsupported();
        if (op != null && !((Enum<?>)field(node, kind.equals("MulOrAdd") ? "specificType" : "type"))
                .name().equals(op)) throw new Unsupported();
    }

}
