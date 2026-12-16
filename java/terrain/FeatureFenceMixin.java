package horizon.terrain.mixin;

import horizon.terrain.GenerationPipeline;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class FeatureFenceMixin {
    // Observe the whole stage, including work deferred before ChunkStep.doWork.
    @Inject(method = "applyStep", at = @At("RETURN"), require = 0)
    private void horizon$features(GenerationChunkHolder holder, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> ci) {
        if (step == ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES))
            GenerationPipeline.trackFeatures(holder, ci.getReturnValue());
    }
}
