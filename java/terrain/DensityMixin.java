package horizon.terrain.mixin;

import horizon.terrain.BoundDensity;
import org.spongepowered.asm.mixin.Mixin;

// The target is a package-private record. Its existing public record
// accessors implement the interface; do not inject into every fillArray.
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Ap2")
abstract class DensityMixin implements BoundDensity.Binary {}
