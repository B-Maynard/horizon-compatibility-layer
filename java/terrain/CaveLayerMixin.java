package horizon.terrain.mixin;

import horizon.terrain.CaveCubes;
import horizon.terrain.Terrain;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets = {"com.yungnickyoung.minecraft.bettercaves.worldgen.layer.CaveLayer",
                  "com.yungnickyoung.minecraft.bettercaves.worldgen.layer.CavernLayer"}, remap = false)
abstract class CaveLayerMixin {
    @Group(name = "horizonCubes", min = 2, max = 2)
    @Redirect(method = "carveChunk", at = @At(value = "NEW", target = "java/util/HashMap"))
    private HashMap<Object, Object> horizon$table() {
        return Terrain.enabled && CaveCubes.SUPPORTED ? new CaveCubes() : new HashMap<>();
    }

    @Group(name = "horizonCubes", min = 2, max = 2)
    @Redirect(method = "carveChunk", at = @At(value = "INVOKE",
            target = "Lcom/yungnickyoung/minecraft/bettercaves/noise/NoiseGen;interpolateNoiseCube("
                    + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;II)[[[[D"))
    private double[][][][] horizon$defer(@Coerce Object generator, BlockPos from, BlockPos to, int min, int max) {
        return CaveCubes.defer((CaveCubes.Generator)generator, from, to, min, max);
    }
}
