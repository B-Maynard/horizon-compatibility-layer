package horizon.terrain.mixin;

import horizon.terrain.SliceMemo;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The seeded, unbound marker is shared across chunks; the interpolator
// returned by the visitor is not. Keep the former as an identity key.
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$MarkerOrMarked")
interface MarkerMixin {
    @Inject(method = "mapAll", at = @At("RETURN"), require = 0)
    private void horizon$identify(DensityFunction.Visitor visitor, CallbackInfoReturnable<DensityFunction> result) {
        if (result.getReturnValue() instanceof SliceMemo.Key key) key.horizon$source(this);
    }
}
