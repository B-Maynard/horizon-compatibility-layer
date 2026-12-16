package horizon.terrain.mixin;

import horizon.terrain.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets = "com.yungnickyoung.minecraft.bettercaves.worldgen.liquidregion.LiquidRegions", remap = false)
abstract class LiquidMixin {
    // Redirect only the two reads in the pinned loader. Cancelling its
    // method at HEAD could allocate a callback for every aquifer sample.
    @Redirect(method = "getOrCreateLiquidBlocksForChunk", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/ConcurrentHashMap;containsKey(Ljava/lang/Object;)Z"))
    private boolean horizon$present(ConcurrentHashMap<ChunkPos, ?> cache, Object key) {
        return Terrain.enabled && !Terrain.VERIFY && CaveCubes.SUPPORTED
                && key instanceof ChunkPos pos && LiquidMemo.present(cache, pos) || cache.containsKey(key);
    }

    @Redirect(method = "getOrCreateLiquidBlocksForChunk", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/ConcurrentHashMap;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object horizon$table(ConcurrentHashMap<ChunkPos, ?> cache, Object key) {
        if (Terrain.enabled && CaveCubes.SUPPORTED && key instanceof ChunkPos pos) {
            var known = LiquidMemo.lookup(cache, pos);
            if (known != null) return known;
        }
        return cache.get(key);
    }
}
