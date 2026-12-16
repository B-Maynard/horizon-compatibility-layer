package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import horizon.terrain.DepthPlan;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.material.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(SurfaceSystem.class)
abstract class SurfaceMixin {
    @Redirect(method = "buildSurface", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$RuleSource;apply(Ljava/lang/Object;)Ljava/lang/Object;"))
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object horizon$dispatch(SurfaceRules.RuleSource source, Object context) {
        var original = ((java.util.function.Function)source).apply(context);
        return DepthPlan.dispatch(context, original);
    }

    @Redirect(method = {"isStone", "buildSurface"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;isEmpty()Z"))
    private boolean horizon$empty(FluidState fluid) {
        return Terrain.enabled && !Terrain.VERIFY && fluid == Fluids.EMPTY.defaultFluidState() || fluid.isEmpty();
    }
}
