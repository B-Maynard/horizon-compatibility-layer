package horizon.compat.trace;

import horizon.compat.Replay;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkStatusTasks.class)
abstract class Trace {
    @Inject(method = "initializeLight", at = @At("HEAD"))
    private static void hc$light(WorldGenContext ctx, ChunkStep step, StaticCache2D<GenerationChunkHolder> cache,
                                 ChunkAccess chunk, CallbackInfoReturnable<?> call) {
        if (chunk.getPos().getChessboardDistance(71, 41) <= 1)
            System.out.println("[light-trace] " + ctx.level().dimension().identifier() + " "
                    + chunk.getPos().x() + "," + chunk.getPos().z());
    }

    // Hash only the target, not the entire writer's footprint. The first
    // before/last after hashes bracket all nine writes to that target.
    @Unique
    private static void hc$mark(String kind, WorldGenContext ctx, StaticCache2D<GenerationChunkHolder> cache,
                                ChunkAccess chunk) {
        if (chunk.getPos().getChessboardDistance(71, 41) > 1) return;
        var focus = cache.get(71, 41).getChunkIfPresentUnchecked(ChunkStatus.CARVERS);
        long hash = 0;
        for (var section : focus.getSections()) {
            for (int i = 0; i < 4096; i++) {
                var state = section.getBlockState(i & 15, i >> 8, (i >> 4) & 15);
                hash = hash * 31 + BuiltInRegistries.BLOCK.getId(state.getBlock());
            }
        }
        System.out.println("[placement-trace] " + ctx.level().dimension().identifier() + " " + chunk.getPos().x()
                + "," + chunk.getPos().z() + " " + kind + " " + hash + " " + ctx.generator().getClass().getSimpleName());
    }

    @Inject(method = "generateFeatures", at = @At("HEAD"))
    private static void hc$before(WorldGenContext ctx, ChunkStep step, StaticCache2D<GenerationChunkHolder> cache,
                                  ChunkAccess chunk, CallbackInfoReturnable<?> call) {
        hc$mark("before", ctx, cache, chunk);
    }

    @Inject(method = "generateFeatures", at = @At("RETURN"))
    private static void hc$after(WorldGenContext ctx, ChunkStep step, StaticCache2D<GenerationChunkHolder> cache,
                                 ChunkAccess chunk, CallbackInfoReturnable<?> call) {
        hc$mark("after", ctx, cache, chunk);
    }
}

@Mixin(ChunkStep.class)
abstract class StepOrder {
    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void hc$order(WorldGenContext ctx, StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
                          CallbackInfoReturnable<CompletableFuture<ChunkAccess>> call) {
        var step = (ChunkStep)(Object)this;
        if (step.targetStatus() != ChunkStatus.FEATURES || chunk.getPos().getChessboardDistance(71, 41) > 1
                || step != ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES) || !Replay.active()) return;
        call.setReturnValue(Replay.submit(ctx.level().dimension().identifier().toString(),
                chunk.getPos().x() + "," + chunk.getPos().z(), () -> step.apply(ctx, cache, chunk)));
    }
}

@Mixin(PlacedFeature.class)
abstract class Feature {
    @Inject(method = "placeWithBiomeCheck", at = @At("RETURN"))
    private void hc$place(WorldGenLevel level, ChunkGenerator generator, RandomSource rng, BlockPos pos,
                          CallbackInfoReturnable<Boolean> call) {
        if (!(level instanceof WorldGenRegion region) || region.getCenter().getChessboardDistance(71, 41) > 1) return;
        String dim = region.getLevel().dimension().identifier().toString();
        if (!dim.matches("minecraft:the_nether|twilightforest:twilight_forest|witchery:.*")) return;
        var id = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).getKey((PlacedFeature)(Object)this);
        System.out.println("[feature-trace] " + dim + " " + region.getCenter().x() + "," + region.getCenter().z()
                + " " + id + " " + call.getReturnValue());
    }
}
