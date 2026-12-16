package horizon.terrain;

import java.util.concurrent.atomic.LongAdder;
import net.minecraft.world.level.levelgen.Beardifier;

/** Reuse the temporary right-hand array in the final density sum. */
final class StructurePlan extends BoundDensity {
    static final LongAdder cells = new LongAdder();
    private final TailPlan density;
    private final Beardifier structures;
    private final double[] scratch;
    private boolean busy;

    StructurePlan(Binary root, Cell owner, int size) throws ReflectiveOperationException, Unsupported {
        super(root, owner);
        expect(root, "Ap2", "ADD");
        density = (TailPlan)root.argument1();
        structures = (Beardifier)root.argument2();
        scratch = new double[size];
    }

    @Override public void fillArray(double[] out, ContextProvider ctx) {
        if (ctx != owner || out.length != scratch.length || !owner.horizon$filling()
                || busy || !Terrain.enabled || Terrain.VERIFY) {
            root.fillArray(out, ctx);
            return;
        }
        // Both operands still see the original mutable cursor, in order.
        // Even EMPTY can have mod hooks; don't assume its contribution is zero.
        busy = true;
        try {
            density.fillArray(out, ctx);
            structures.fillArray(scratch, ctx);
            for (int i = 0; i < out.length; i++) out[i] += scratch[i];
            cells.increment();
        } finally {
            busy = false;
        }
    }
}
