package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkVeinBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.level.block.SculkVeinBlock$SculkVeinSpreaderConfig")
abstract class VeinMixin {
    // Reject a solid target before consulting its neighbors. Vanilla accepts
    // only replaceable states, air, water sources and the vein itself. Never
    // fast-accept: all face, fluid and substrate checks remain Minecraft's.
    @Inject(method = "stateCanBeReplaced", at = @At("HEAD"), cancellable = true, require = 0)
    private void horizon$solid(BlockGetter level, BlockPos source, BlockPos target, Direction face,
                               BlockState state, CallbackInfoReturnable<Boolean> result) {
        if (!Terrain.enabled || Terrain.VERIFY || !(level instanceof WorldGenRegion)
                || state.canBeReplaced() || state.isAir()) return;
        var block = state.typeHolder().value();
        if (!(block instanceof SculkVeinBlock) && block != Blocks.WATER) result.setReturnValue(false);
    }
}
