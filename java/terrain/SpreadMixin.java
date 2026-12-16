package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import horizon.terrain.VeinChecks;
import horizon.terrain.VeinPlacement;
import net.minecraft.core.BlockPos;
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

    // Sculk growth can traverse the six faces millions of times. Avoid a
    // stream per face, without batching or reordering world reads and writes.
    @Inject(method = "spreadAll", at = @At("HEAD"), cancellable = true, require = 0)
    private void horizon$spread(BlockState state, LevelAccessor level, BlockPos pos, boolean postprocess,
                                CallbackInfoReturnable<Long> result) {
        if (!Terrain.enabled || Terrain.VERIFY || !(level instanceof WorldGenRegion)
                || !getClass().equals(MultifaceSpreader.class)) return;
        var spreader = (MultifaceSpreader)(Object)this;
        if (!(config instanceof VeinChecks checks) || !(Blocks.SCULK_VEIN instanceof SculkVeinBlock vein)
                || (spreader != vein.getSpreader() && spreader != vein.getSameSpaceSpreader())) return;

        long count = 0;
        long rejected = 0;
        int blocked = 0;
        boolean other = config.isOtherBlockValidAsSource(state);
        int faces = other ? 0 : VeinPlacement.faces(state);
        if (faces < 0) return;
        var types = config.getSpreadTypes();
        for (var path : VeinPlacement.paths(faces, other)) {
            var to = path.to();
            // A rejected source face and a sturdy plane target rule out
            // all three attempts toward this side, until the next write.
            if ((blocked & rejected & path.same()) != 0) continue;
            for (var type : types) {
                long bit = type == SpreadType.SAME_POSITION ? path.same()
                        : type == SpreadType.SAME_PLANE ? path.plane() : path.corner();
                if ((rejected & bit) != 0) continue;
                // To wrap from A toward B, the vein needs the face
                // opposite B on A+B. Vanilla rejects a sturdy face on B
                // between those positions. The preceding plane test has
                // often read that exact neighbor already.
                if (type == SpreadType.WRAP_AROUND && (blocked & path.same()) != 0) continue;
                var target = type.getSpreadPos(pos, to, path.from());
                var current = level.getBlockState(target.pos());
                // A solid cannot host any of the six same-position faces.
                // Clear every bit before a possible write, even on failure.
                if (!current.canBeReplaced() && !current.isAir()
                        && !(current.getBlock() instanceof SculkVeinBlock) && current.getBlock() != Blocks.WATER) {
                    rejected |= type == SpreadType.SAME_POSITION ? 63L : bit;
                    if (type == SpreadType.SAME_PLANE && horizon$solid(current)
                            && current.isFaceSturdy(level, target.pos(), to.getOpposite()))
                        blocked |= (int)path.same();
                    continue;
                }
                if (!VeinPlacement.test(checks, vein, level, pos, target.pos(), target.face(), current)) {
                    if (type == SpreadType.SAME_POSITION) rejected |= bit;
                    continue;
                }
                rejected = 0;
                blocked = 0;
                if (spreader.spreadToFace(level, target, postprocess).isPresent()) count++;
                break;
            }
        }
        result.setReturnValue(count);
    }

    @Unique
    private static boolean horizon$solid(BlockState state) {
        return state == Blocks.SCULK.defaultBlockState() || state == Blocks.STONE.defaultBlockState()
                || state == Blocks.DEEPSLATE.defaultBlockState() || state == Blocks.TUFF.defaultBlockState()
                || state == Blocks.ANDESITE.defaultBlockState() || state == Blocks.GRANITE.defaultBlockState()
                || state == Blocks.DIORITE.defaultBlockState();
    }
}
