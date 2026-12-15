package horizon.terrain.mixin;

import horizon.terrain.Carvers;
import horizon.terrain.GenerationPipeline;
import java.util.function.Supplier;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(NoiseBasedChunkGenerator.class)
abstract class CarverBiomeMixin {
    // Even disjoint carving masks query a common 17x17 area. Serialize
    // Minecraft's lazy initialization of the biome settings on each neighbor.
    @SuppressWarnings("deprecation")
    @Redirect(method = "applyCarvers", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ChunkAccess;carverBiome(Ljava/util/function/Supplier;)"
                    + "Lnet/minecraft/world/level/biome/BiomeGenerationSettings;"))
    private BiomeGenerationSettings horizon$biome(ChunkAccess chunk, Supplier<BiomeGenerationSettings> factory) {
        if (!GenerationPipeline.parallel()) return chunk.carverBiome(factory);
        Carvers.guarded();
        synchronized (chunk) {
            return chunk.carverBiome(factory);
        }
    }
}
