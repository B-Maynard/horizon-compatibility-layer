package horizon.terrain.mixin;

import horizon.terrain.GenerationPipeline;
import horizon.terrain.Terrain;
import java.util.concurrent.CompletableFuture;
import net.minecraft.util.Util;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(SavedDataStorage.class)
abstract class FlushMixin {
    @Unique private static final ScopedValue<SavedDataStorage> horizon$flushing = ScopedValue.newInstance();

    // A forced save joins every dimension before moving to the next one.
    // Keep Minecraft's actual future, including its chain of prior writes.
    @Redirect(method = "saveAndJoin", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/SavedDataStorage;scheduleSave()Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<?> horizon$flush(SavedDataStorage storage) {
        if (!Terrain.enabled || !GenerationPipeline.parallel()) return storage.scheduleSave();
        return ScopedValue.where(horizon$flushing, storage).call(storage::scheduleSave);
    }

    // These are independent files on the cached I/O executor, not CPU
    // workers. Let file forces overlap, without raising the concurrency
    // of background autosaves across many dimensions.
    @Redirect(method = "scheduleSave", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;maxAllowedExecutorThreads()I"))
    private int horizon$batches() {
        int normal = Util.maxAllowedExecutorThreads();
        if (!horizon$flushing.isBound() || horizon$flushing.get() != (Object)this) return normal;
        Terrain.flushSchedules.increment();
        return normal >= 24 ? normal : Math.min(24, normal * 4);
    }
}
