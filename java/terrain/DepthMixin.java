package horizon.terrain.mixin;

import horizon.terrain.DepthPlan;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$SequenceRuleSource")
abstract class DepthMixin {
    @ModifyArg(method = "apply(Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;)"
            + "Lnet/minecraft/world/level/levelgen/SurfaceRules$SurfaceRule;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$SequenceRule;"
                    + "<init>(Ljava/util/List;)V"), require = 0)
    private List<?> horizon$prune(List<?> rules) {
        return DepthPlan.prune(rules);
    }

    @Inject(method = "apply(Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;)"
            + "Lnet/minecraft/world/level/levelgen/SurfaceRules$SurfaceRule;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void horizon$depth(@Coerce Object context, CallbackInfoReturnable<Object> result) {
        var original = result.getReturnValue();
        var optimized = DepthPlan.bind(context, original);
        if (optimized != original) result.setReturnValue(optimized);
    }
}

@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$StoneDepthCheck$1StoneDepthCondition")
abstract class StoneDepthMixin implements DepthPlan.Test {}
