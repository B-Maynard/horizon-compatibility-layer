package horizon.terrain;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.Util;
import net.minecraft.util.thread.ConsecutiveExecutor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Experimental single-writer lanes for adjacent stages, using Minecraft's existing worker pool. */
public final class GenerationPipeline {
    // Never switch lanes mid-run, even if verification of an unrelated kernel fails.
    private static final boolean ACTIVE = Terrain.enabled && !Terrain.VERIFY
            && "on".equals(System.getenv("HORIZON_TERRAIN_PIPELINE"));
    private static final ConsecutiveExecutor STARTS = ACTIVE ? lane("starts") : null;
    private static final ConsecutiveExecutor SURFACE = ACTIVE ? lane("surface") : null;
    private static final ConsecutiveExecutor CARVERS = ACTIVE ? lane("carvers") : null;
    // Neighboring feature passes can write the same chunk. Serialize all of
    // them, including their light initialization, on the very same queue.
    private static final ConsecutiveExecutor FEATURES = ACTIVE ? lane("features") : null;
    static final LongAdder dispatched = new LongAdder();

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
        // propagation. No worker blocks on its own pool. Never parallelize
        // carvers with each other (mods maintain per-level mutable state).
        dispatched.increment();
        return CompletableFuture.supplyAsync(() -> task.doWork(context, step, cache, chunk), lane::schedule)
                .thenCompose(future -> future);
    }
}
