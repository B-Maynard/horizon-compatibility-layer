package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(WorldGenRegion.class)
abstract class RegionMixin {
    @Shadow @Final private ChunkStep generatingStep;
    @Shadow @Final private ChunkAccess center;
    @Unique private final ChunkAccess[] horizon$neighbors = new ChunkAccess[16];

    @Unique private final long[] horizon$positions = new long[16];

    // Cache only a successful ordinary block lookup on this region. The
    // feature step pins its 3x3 carver dependencies until it completes.
    // Explicit status queries, including requests for a higher generation
    // stage, must always pass through the original dependency checks.
    @Redirect(method = "getChunk(II)Lnet/minecraft/world/level/chunk/ChunkAccess;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/WorldGenRegion;"
                    + "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;)"
                    + "Lnet/minecraft/world/level/chunk/ChunkAccess;"))
    private ChunkAccess horizon$neighbor(WorldGenRegion region, int x, int z, ChunkStatus status) {
        if (!Terrain.enabled || status != ChunkStatus.EMPTY || generatingStep.targetStatus() != ChunkStatus.FEATURES)
            return region.getChunk(x, z, status);
        int i = ((x & 3) << 2) | (z & 3);
        var known = horizon$neighbors[i];
        long key = ((long)x << 32) | (z & 0xffffffffL);
        if (known != null && horizon$positions[i] == key) {
            if (!Terrain.VERIFY) return known;
            var actual = region.getChunk(x, z, status);
            if (actual != known) Terrain.disable("region neighbor changed");
            return actual;
        }
        return region.getChunk(x, z, status);
    }

    // getNoiseBiome uses the explicit BIOMES overload. Only consult the
    // cache after Minecraft has accepted the requested status and resolved
    // that position to the same pinned CARVERS dependency.
    @Redirect(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/GenerationChunkHolder;"
                    + "getChunkIfPresentUnchecked(Lnet/minecraft/world/level/chunk/status/ChunkStatus;)"
                    + "Lnet/minecraft/world/level/chunk/ChunkAccess;"))
    private ChunkAccess horizon$resolved(GenerationChunkHolder holder, ChunkStatus dependency,
                                         int x, int z, ChunkStatus requested, boolean required) {
        if (!Terrain.enabled || generatingStep.targetStatus() != ChunkStatus.FEATURES
                || dependency != ChunkStatus.CARVERS || center.getPos().getChessboardDistance(x, z) > 1
                || (requested != ChunkStatus.EMPTY && requested != ChunkStatus.BIOMES))
            return holder.getChunkIfPresentUnchecked(dependency);
        int i = ((x & 3) << 2) | (z & 3);
        long key = ((long)x << 32) | (z & 0xffffffffL);
        var known = horizon$neighbors[i];
        if (known != null && horizon$positions[i] == key) {
            if (!Terrain.VERIFY) return known;
            var actual = holder.getChunkIfPresentUnchecked(dependency);
            if (actual != known) Terrain.disable("region dependency changed");
            return actual;
        }
        var actual = holder.getChunkIfPresentUnchecked(dependency);
        if (actual != null) {
            horizon$positions[i] = key;
            horizon$neighbors[i] = actual;
        }
        return actual;
    }
}
