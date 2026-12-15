package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.server.level.*;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(WorldGenRegion.class)
abstract class RegionMixin {
    @Shadow @Final private ChunkStep generatingStep;
    @Unique private final ChunkAccess[] horizon$neighbors = new ChunkAccess[16];

    // Keep Minecraft's permission, radius and dependency checks. While this
    // feature pass runs, its 3x3 carver dependencies are already complete
    // and cannot advance to FULL until this chunk's light initialization.
    @Redirect(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/GenerationChunkHolder;"
                    + "getChunkIfPresentUnchecked(Lnet/minecraft/world/level/chunk/status/ChunkStatus;)"
                    + "Lnet/minecraft/world/level/chunk/ChunkAccess;"))
    private ChunkAccess horizon$neighbor(GenerationChunkHolder holder, ChunkStatus status) {
        if (!Terrain.enabled || status != ChunkStatus.CARVERS || generatingStep.targetStatus() != ChunkStatus.FEATURES)
            return holder.getChunkIfPresentUnchecked(status);
        var pos = holder.getPos();
        int i = ((pos.x() & 3) << 2) | (pos.z() & 3);
        var known = horizon$neighbors[i];
        if (known != null && known.getPos().equals(pos)) {
            if (!Terrain.VERIFY) return known;
            var actual = holder.getChunkIfPresentUnchecked(status);
            if (actual != known) Terrain.disable("region neighbor changed");
            return actual;
        }
        return horizon$neighbors[i] = holder.getChunkIfPresentUnchecked(status);
    }
}
