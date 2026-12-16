package horizon.terrain.mixin;

import horizon.terrain.CaveCubes;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "com.yungnickyoung.minecraft.bettercaves.noise.NoiseGen", remap = false)
abstract class CubeMixin implements CaveCubes.Generator {
    @Invoker("generateNoiseColumn")
    public abstract double[][] horizon$column(int x, int z, int bottom, int top);
}
