package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.MultifaceSpreader;
import net.minecraft.world.level.block.MultifaceSpreader.SpreadType;
import net.minecraft.world.level.block.SculkVeinBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultifaceSpreader.class)
abstract class SpreadMixin {
    @Shadow @Final private MultifaceSpreader.SpreadConfig config;
    @Unique private static final Direction[] horizon$faces = Direction.stream().toArray(Direction[]::new);

    // Sculk growth can traverse the six faces millions of times. Avoid a
    // stream per face, without batching or reordering world reads and writes.
    @Inject(method = "spreadAll", at = @At("HEAD"), cancellable = true, require = 0)
    private void horizon$spread(BlockState state, LevelAccessor level, BlockPos pos, boolean postprocess,
                                CallbackInfoReturnable<Long> result) {
        if (!Terrain.enabled || Terrain.VERIFY || !(level instanceof WorldGenRegion)
                || !getClass().equals(MultifaceSpreader.class)) return;
        var spreader = (MultifaceSpreader)(Object)this;
        if (!(Blocks.SCULK_VEIN instanceof SculkVeinBlock vein)
                || (spreader != vein.getSpreader() && spreader != vein.getSameSpaceSpreader())) return;

        long count = 0;
        int rejected = 0;
        boolean other = config.isOtherBlockValidAsSource(state);
        var types = config.getSpreadTypes();
        for (var from : horizon$faces) {
            if (!other && !config.hasFace(state, from)) continue;
            for (var to : horizon$faces) {
                if (from.getAxis() == to.getAxis() || (!other && config.hasFace(state, to))) continue;
                for (var type : types) {
                    // SAME_POSITION depends on "to", not "from". A rejection
                    // stays valid until the next placement attempt.
                    int bit = type == SpreadType.SAME_POSITION ? 1 << to.ordinal() : 0;
                    if ((rejected & bit) != 0) continue;
                    var target = type.getSpreadPos(pos, to, from);
                    if (!config.canSpreadInto(level, pos, target)) {
                        rejected |= bit;
                        continue;
                    }
                    rejected = 0;
                    if (spreader.spreadToFace(level, target, postprocess).isPresent()) count++;
                    break;
                }
            }
        }
        result.setReturnValue(count);
    }
}
