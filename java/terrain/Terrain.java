package horizon.terrain;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.concurrent.atomic.LongAdder;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@Mod("horizonterrain")
@EventBusSubscriber(modid = "horizonterrain")
public final class Terrain {
    static final String MODE = System.getenv("HORIZON_TERRAIN");
    public static final boolean VERIFY = "verify".equals(MODE);
    static final LongAdder javaNanos = new LongAdder(), rustNanos = new LongAdder();
    static final LongAdder columns = new LongAdder();
    static final LongAdder checked = new LongAdder(), used = new LongAdder();
    static final LongAdder tails = new LongAdder();
    private record Kernels(MethodHandle cave, MethodHandle surface) {}
    private static final Kernels KERNELS = load();
    private static final MethodHandle FILL = KERNELS == null ? null : KERNELS.cave;
    private static final MethodHandle SURFACE = KERNELS == null ? null : KERNELS.surface;
    public static volatile boolean enabled = FILL != null;

    private static MethodHandle bind(SymbolLookup symbols, String name) {
        return Linker.nativeLinker().downcallHandle(symbols.find(name).orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT), Linker.Option.critical(true));
    }

    private static Kernels load() {
        if (!VERIFY && !"on".equals(MODE)) return null;
        try {
            Path path = Path.of(System.mapLibraryName("horizon_terrain")).toAbsolutePath();
            var symbols = SymbolLookup.libraryLookup(path, Arena.global());
            var handle = new Kernels(bind(symbols, "horizon_cave_cell_v1"),
                    bind(symbols, "horizon_surface_cell_v1"));
            System.out.println("[Horizon terrain] loaded mode=" + MODE);
            return handle;
        } catch (RuntimeException | LinkageError e) {
            System.err.println("[Horizon terrain] Java fallback: " + e);
            return null;
        }
    }

    static int fill(double[] input, double[] output) {
        try {
            return (int) FILL.invokeExact(MemorySegment.ofArray(input), input.length,
                    MemorySegment.ofArray(output), output.length);
        } catch (Throwable e) {
            if (e instanceof VirtualMachineError fatal) throw fatal;
            disable(e.toString());
            return -1;
        }
    }

    static int applySurface(double[] input, double[] output) {
        try {
            return (int) SURFACE.invokeExact(MemorySegment.ofArray(input), input.length,
                    MemorySegment.ofArray(output), output.length);
        } catch (Throwable e) {
            if (e instanceof VirtualMachineError fatal) throw fatal;
            disable(e.toString());
            return -1;
        }
    }

    public static void disable(String reason) {
        enabled = false;
        System.err.println("[Horizon terrain] Java fallback: " + reason);
    }

    @SubscribeEvent
    public static void report(ServerStoppingEvent event) {
        if (VERIFY && checked.sum() > 0) {
            System.out.println("[Horizon terrain] verification ns/cell: java=" + javaNanos.sum() / checked.sum()
                    + " native=" + rustNanos.sum() / checked.sum());
        }
        if (FILL != null) System.out.println("[Horizon terrain] checked=" + checked.sum()
                + " accelerated=" + used.sum() + " enabled=" + enabled + " columnPlans=" + columns.sum()
                + " templateExclusions=" + TemplateBounds.excluded.sum()
                + " approxNoiseHits=" + NoiseMemo.hits.sum() + " approxNoiseMisses=" + NoiseMemo.misses.sum()
                + " dispatched=" + GenerationPipeline.dispatched.sum()
                + " interpolationChecks=" + Interpolation.verified.sum() + " surfaceHits=" + SurfaceMemo.hits.sum()
                + " tailCells=" + tails.sum());
    }
}
