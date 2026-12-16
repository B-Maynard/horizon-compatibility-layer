package horizon.terrain.mixin;

import horizon.terrain.Carvers;
import horizon.terrain.CaveCubes;
import horizon.terrain.LiquidMemo;
import horizon.terrain.Terrain;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Shadow;
import horizon.terrain.GenerationPipeline;
import java.util.function.Supplier;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(NoiseBasedChunkGenerator.class)
abstract class CarverBiomeMixin {
    @Shadow private ChunkAccess doFill(Blender blender, StructureManager structures, RandomState random,
                                       ChunkAccess chunk, int min, int size) { throw new AssertionError(); }

    @Redirect(method = "lambda$fillFromNoise$0", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/NoiseBasedChunkGenerator;doFill("
                    + "Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/StructureManager;"
                    + "Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;"
                    + "II)Lnet/minecraft/world/level/chunk/ChunkAccess;"))
    private ChunkAccess horizon$fill(NoiseBasedChunkGenerator generator, Blender blender, StructureManager structures,
                                     RandomState random, ChunkAccess chunk, int min, int size) {
        if (!Terrain.enabled || !CaveCubes.SUPPORTED) return doFill(blender, structures, random, chunk, min, size);
        return LiquidMemo.during(chunk.getPos(), () -> doFill(blender, structures, random, chunk, min, size));
    }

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
