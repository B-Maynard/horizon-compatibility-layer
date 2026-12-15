package horizon.terrain.mixin;

import horizon.terrain.GenerationPipeline;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(ChunkStep.class)
abstract class StepMixin {
    @Redirect(method = "apply", require = 0, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/world/level/chunk/status/ChunkStatusTask;doWork("
                    + "Lnet/minecraft/world/level/chunk/status/WorldGenContext;"
                    + "Lnet/minecraft/world/level/chunk/status/ChunkStep;"
                    + "Lnet/minecraft/util/StaticCache2D;Lnet/minecraft/world/level/chunk/ChunkAccess;"
                    + ")Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ChunkAccess> horizon$submit(ChunkStatusTask task, WorldGenContext context,
            ChunkStep step, StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk) {
        return GenerationPipeline.run(task, context, step, cache, chunk);
    }
}
