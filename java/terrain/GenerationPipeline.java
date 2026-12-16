package horizon.terrain;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.Util;
import net.minecraft.util.thread.ConsecutiveExecutor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Experimental scheduling for adjacent stages with bounded, nonblocking write lanes. */
public final class GenerationPipeline {
    // Never switch lanes mid-run, even if verification of an unrelated kernel fails.
    private static final boolean ACTIVE = Terrain.enabled && !Terrain.VERIFY
            && "on".equals(System.getenv("HORIZON_TERRAIN_PIPELINE"));
    // Calls that have reserved an exclusive write footprint must not sit
    // behind a worker's local noise work. A bounded FIFO lets these short
    // synchronous phases finish while vanilla workers fill distant chunks.
    private static final boolean PARALLEL = ACTIVE && "on".equals(System.getenv("HORIZON_TERRAIN_PARALLEL"));
    private static final int WIDTH = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 5);
    private static final Executor WRITERS = PARALLEL ? writers() : null;

    private static Executor writers() {
        // The gate submits at most WIDTH decorations, one additional
        // light handoff and one job for each of the two carver lanes.
        // Release dormant workers when players stop exploring.
        var pool = new ThreadPoolExecutor(WIDTH + 3, WIDTH + 3, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), Thread.ofPlatform().daemon().name("Worker-Horizon-", 1).factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static final ConsecutiveExecutor STARTS = ACTIVE ? lane("starts") : null;
    private static final ConsecutiveExecutor SURFACE = ACTIVE ? lane("surface") : null;
    private static final ConsecutiveExecutor CARVERS = PARALLEL
            ? new ConsecutiveExecutor(WRITERS, "horizon-carvers") : ACTIVE ? lane("carvers") : null;
    // Neighboring feature passes can write the same chunk. Keep light
    // initialization on their queue, even with spatial scheduling enabled.
    private static final ConsecutiveExecutor FEATURES = ACTIVE ? lane("features") : null;
    private static final DecorationQueue DECORATION = PARALLEL ? new DecorationQueue(WRITERS, WIDTH) : null;
    private static final ConsecutiveExecutor EXTRA_CARVERS = PARALLEL
            ? new ConsecutiveExecutor(WRITERS, "horizon-carvers-extra") : null;
    // Only the synchronous write phase may take shortcuts on ordinary
    // (locked) writes. Never let the flag escape into a completion callback.
    private static final ScopedValue<Boolean> WRITING = ScopedValue.newInstance();
    public static boolean writing() { return WRITING.isBound(); }

    private static final long[] NONE = {};
    private static long[] starts(ChunkAccess chunk) {
        if (!chunk.hasAnyStructureReferences()) return NONE;
        var origins = new LongArrayList();
        for (var refs : chunk.getAllReferences().values()) origins.addAll(refs);
        return origins.toLongArray();
    }

    public static boolean parallel() { return DECORATION != null; }
    static long overlaps() { return DECORATION == null ? 0 : DECORATION.overlaps.sum(); }
    private static final FeatureFence<GenerationChunkHolder> PENDING = new FeatureFence<>();
    static final LongAdder lightWaits = new LongAdder();

    public static void trackFeatures(GenerationChunkHolder holder, CompletableFuture<ChunkAccess> features) {
        if (ACTIVE) PENDING.track(holder, features);
    }

    static final LongAdder dispatched = new LongAdder();

    static boolean active() { return ACTIVE; }

    private static ConsecutiveExecutor lane(String name) {
        return new ConsecutiveExecutor(Util.backgroundExecutor(), "horizon-" + name);
    }

    public static CompletableFuture<ChunkAccess> run(ChunkStatusTask task, WorldGenContext context,
            ChunkStep step, StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk) {
        var status = step.targetStatus();
        var lane = status == ChunkStatus.SURFACE ? SURFACE
                : status == ChunkStatus.CARVERS ? CARVERS
                : status == ChunkStatus.STRUCTURE_STARTS ? STARTS
                : status == ChunkStatus.FEATURES || status == ChunkStatus.INITIALIZE_LIGHT ? FEATURES : null;
        if (lane == null || step.blockStateWriteRadius() > (status == ChunkStatus.FEATURES ? 1 : 0)
                || step != ChunkPyramid.GENERATION_PYRAMID.getStepTo(status)
                || context.generator().getClass() != NoiseBasedChunkGenerator.class) {
            return task.doWork(context, step, cache, chunk);
        }
        // ChunkStep still owns dependency checks, status publication and failure
        // propagation. No worker blocks on its own pool.
        dispatched.increment();
        if (status == ChunkStatus.INITIALIZE_LIGHT) {
            var pos = chunk.getPos();
            var ready = PENDING.beforeLight(cache, pos.x(), pos.z());
            if (!ready.isDone()) {
                lightWaits.increment();
                return ready.thenCompose(unused -> dispatch(task, context, step, cache, chunk, lane));
            }
        }
        return dispatch(task, context, step, cache, chunk, lane);
    }

    private static CompletableFuture<ChunkAccess> dispatch(ChunkStatusTask task, WorldGenContext context,
            ChunkStep step, StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk, ConsecutiveExecutor lane) {
        var status = step.targetStatus();
        Executor executor = lane::schedule;
        if (lane == SURFACE && DECORATION != null && step.blockStateWriteRadius() == 0) {
            // Surface rules write only this chunk. Neighboring biomes are
            // already available, as for the concurrent noise pass.
            executor = Util.backgroundExecutor();
        } else if (lane == CARVERS && PARALLEL && step.blockStateWriteRadius() == 0
                && ((chunk.getPos().x() ^ chunk.getPos().z()) & 1) != 0 && Carvers.available(context.level())) {
            Carvers.concurrent.increment();
            executor = EXTRA_CARVERS::schedule;
        } else if (lane == FEATURES && DECORATION != null) {
            var pos = chunk.getPos();
            int radius = status == ChunkStatus.FEATURES ? 1 : 0;
            long[] structures = radius == 1 ? starts(chunk) : NONE;
            executor = action -> DECORATION.schedule(pos.x(), pos.z(), radius, structures, action);
        }
        boolean writing = status == ChunkStatus.FEATURES || status == ChunkStatus.SURFACE;
        return CompletableFuture.supplyAsync(() -> {
            if (writing) return ScopedValue.where(WRITING, true).call(() -> task.doWork(context, step, cache, chunk));
            return task.doWork(context, step, cache, chunk);
        }, executor).thenCompose(future -> future);
    }
}
