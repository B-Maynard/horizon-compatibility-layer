package horizon.terrain.mixin;

import horizon.terrain.NoiseMemo;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(DensityFunction.NoiseHolder.class)
abstract class NoiseMixin {
    @Redirect(method = "getValue", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/synth/NormalNoise;getValue(DDD)D"))
    private double horizon$sample(NormalNoise noise, double x, double y, double z) {
        return NoiseMemo.sample(noise, x, y, z);
    }
}
