package horizon.terrain.mixin;

import horizon.terrain.DepthPlan;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.*;

@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$Context")
interface HeightMixin extends DepthPlan.Height {
    @Invoker("getMinSurfaceLevel") int horizon$minimum();
    @Accessor("blockY") int horizon$y();
}
