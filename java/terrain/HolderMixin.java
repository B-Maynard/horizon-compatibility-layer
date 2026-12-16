package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.core.Holder;
import net.minecraft.core.TypedInstance;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

/** Keep the real virtual lookup, including overrides and registry reloads.
 * Separate the two hot state classes from the many other typed instances
 * that share these default methods in a large pack. */
@Mixin(TypedInstance.class)
interface HolderMixin {
    @Redirect(method = {"is(Ljava/lang/Object;)Z", "is(Lnet/minecraft/tags/TagKey;)Z",
            "is(Lnet/minecraft/core/HolderSet;)Z"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/TypedInstance;typeHolder()Lnet/minecraft/core/Holder;"))
    private Holder<?> horizon$holder(TypedInstance<?> instance) {
        if (Terrain.enabled && !Terrain.VERIFY) {
            if (instance instanceof BlockState block) return block.typeHolder();
            if (instance instanceof FluidState fluid) return fluid.typeHolder();
        }
        return instance.typeHolder();
    }
}
