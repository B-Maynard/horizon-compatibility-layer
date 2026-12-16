package horizon.terrain;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.resources.Identifier;
import net.neoforged.fml.ModList;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

@Mod("horizonterrain")
@EventBusSubscriber(modid = "horizonterrain")
public final class Terrain {
    static final String MODE = System.getenv("HORIZON_TERRAIN");
    public static final boolean VERIFY = "verify".equals(MODE);
    static final LongAdder javaNanos = new LongAdder(), rustNanos = new LongAdder();
    static final LongAdder columns = new LongAdder();
    static final LongAdder checked = new LongAdder(), used = new LongAdder();
    public static final LongAdder flushSchedules = new LongAdder();
    static final LongAdder tails = new LongAdder();
    private record Kernels(MethodHandle cave, MethodHandle surface, MethodHandle normal, MethodHandle blended) {}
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
                    bind(symbols, "horizon_surface_cell_v1"),
                    sampler(symbols, "horizon_normal_v1"), sampler(symbols, "horizon_blended_v1"));
            System.out.println("[Horizon terrain] loaded mode=" + MODE);
            return handle;
        } catch (RuntimeException | LinkageError e) {
            System.err.println("[Horizon terrain] Java fallback: " + e);
            return null;
        }
    }

    private static MethodHandle sampler(SymbolLookup symbols, String name) {
        return Linker.nativeLinker().downcallHandle(symbols.find(name).orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_DOUBLE, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE),
                Linker.Option.critical(true));
    }

    static double blended(MemorySegment levels, double x, double y, double z) {
        return noise(KERNELS.blended, levels, x, y, z);
    }

    static double normal(MemorySegment levels, double x, double y, double z) {
        return noise(KERNELS.normal, levels, x, y, z);
    }

    private static double noise(MethodHandle handle, MemorySegment levels, double x, double y, double z) {
        try {
            return (double) handle.invokeExact(levels, (int)(levels.byteSize() / 8), x, y, z);
        } catch (Throwable e) {
            if (e instanceof VirtualMachineError fatal) throw fatal;
            disable(e.toString());
            return Double.NaN;
        }
    }

    // Wrap each plan's two scratch arrays once. These are heap views,
    // not native allocations: the critical call pins them only until return.
    static final class Buffers {
        private final MemorySegment input, output;

        Buffers(double[] input, double[] output) {
            if (input == output) throw new IllegalArgumentException("Overlapping cell buffers");
            this.input = MemorySegment.ofArray(input);
            this.output = MemorySegment.ofArray(output);
        }

        int fill() { return invoke(FILL); }
        int applySurface() { return invoke(SURFACE); }

        private int invoke(MethodHandle handle) {
            try {
                return (int) handle.invokeExact(input, (int)(input.byteSize() / 8),
                        output, (int)(output.byteSize() / 8));
            } catch (Throwable e) {
                if (e instanceof VirtualMachineError fatal) throw fatal;
                disable(e.toString());
                return -1;
            }
        }
    }

    public static void disable(String reason) {
        enabled = false;
        System.err.println("[Horizon terrain] Java fallback: " + reason);
    }

    // Incendium loads the origin synchronously from its first tick load
    // function. Prepare it before ticking starts instead of blocking player
    // movement for several seconds. The function still owns the forceload.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void prepareOrigin(ServerStartedEvent event) {
        if (!enabled || !GenerationPipeline.parallel() || !ModList.get().getModContainerById("incendium")
                .map(mod -> mod.getModInfo().getVersion().toString().equals("5.4.12")).orElse(false)
                || event.getServer().getFunctions().get(Identifier.parse("incendium:technical/load")).isEmpty())
            return;
        var level = event.getServer().overworld();
        if (level.getChunkSource().getChunkNow(0, 0) == null) {
            System.out.println("[Horizon terrain] preparing Incendium load-function chunk");
            level.getChunk(0, 0);
        }
    }

    @SubscribeEvent
    public static void startup(ServerStartedEvent event) {
        if (!enabled) {
            System.out.println("[Horizon terrain] inactive; use start-fast with a native terrain installation");
            return;
        }
        System.out.println("[Horizon terrain] mode=" + MODE + " pipeline=" + GenerationPipeline.active()
                + " parallel=" + GenerationPipeline.parallel()
                + " nativeCalls=" + used.sum() + " dispatched=" + GenerationPipeline.dispatched.sum());
    }

    private static void release(net.minecraft.server.MinecraftServer server) {
        if (!GenerationPipeline.parallel()) return;
        for (var level : server.getAllLevels()) {
            if (level.getChunkSource().chunkMap.getDistanceManager() instanceof ArrivalPacer.Owner owner)
                owner.horizon$release();
        }
    }

    @SubscribeEvent
    public static void advance(ServerTickEvent.Pre event) {
        release(event.getServer());
    }

    @SubscribeEvent
    public static void report(ServerStoppingEvent event) {
        release(event.getServer());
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
                + " tailCells=" + tails.sum() + " overlaps=" + GenerationPipeline.overlaps()
                + " lightWaits=" + GenerationPipeline.lightWaits.sum()
                + " latticeHits=" + SliceMemo.hits.sum() + " latticeChecks=" + SliceMemo.verified.sum()
                + " normalChecks=" + NormalPlan.checks.sum() + " blendedChecks=" + BlendedPlan.checks.sum()
                + " planarChecks=" + PlanarNoise.checks.sum() + " volumeChecks=" + NormalPlan.volumeChecks.sum()
                + " extraCarvers=" + Carvers.concurrent.sum()
                + " depthChecks=" + DepthPlan.checks.sum() + " dispatchChecks=" + DepthPlan.dispatchChecks.sum()
                + " biomeExclusions=" + DepthPlan.excluded.sum()
                + " arrivals=" + FlightPath.arrivals.sum() + " flightHints=" + FlightPath.hints.sum()
                + " paced=" + FlightPath.paced.sum()
                + " placementWalks=" + PlacementWalk.walks.sum()
                + " liquidHits=" + LiquidMemo.hits.sum()
                + " deferred=" + CaveCubes.deferred.sum() + " sampled=" + CaveCubes.sampled.sum()
                + " flushSchedules=" + flushSchedules.sum() + " fastStreams=" + FastDeflate.streams.sum()
                + " veinChecks=" + VeinPlacement.comparisons.sum()
                + " stateChecks=" + StatePlan.checks.sum()
                + " structureCells=" + StructurePlan.cells.sum()
                + " cubeChecks=" + CaveCubes.checks.sum()
                + " cubicChecks=" + CubicMemo.checked.sum());
    }
}
