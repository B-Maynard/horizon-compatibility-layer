package horizon.terrain.mixin;

import horizon.terrain.Carvers;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo
@Mixin(targets = "com.yungnickyoung.minecraft.bettercaves.worldgen.controller.MasterController", remap = false)
abstract class CaveCacheMixin {
    @Shadow @Final private ServerLevel serverLevel;
    @Shadow @Final @Mutable private Set<ChunkPos> carvedChunkCache;
    @Unique private boolean horizon$pending;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void horizon$cache(CallbackInfo ci) {
        // ChunkStep owns exactly one carver pass per chunk. The controller
        // still suppresses duplicate visits within that pass, but other
        // chunks can safely update their own entries concurrently.
        if (Carvers.supported() && carvedChunkCache.isEmpty()) {
            carvedChunkCache = ConcurrentHashMap.newKeySet();
            horizon$pending = true;
        }
    }

    @Inject(method = "carve", at = @At("RETURN"), require = 0)
    private void horizon$publish(CallbackInfoReturnable<Boolean> result) {
        if (horizon$pending) {
            horizon$pending = false;
            Carvers.publish(serverLevel);
        }
    }
}
