package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LevelChunkSection.class)
abstract class SectionMixin {
    // Avoid three registry lookups per state for common terrain writes.
    // Leave custom blocks and ordinary (locked) edits to NeoForge.
    @Redirect(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)"
            + "Lnet/minecraft/world/level/block/state/BlockState;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isEmpty()Z"))
    private boolean horizon$empty(BlockState state, int x, int y, int z, BlockState replacement, boolean lock) {
        if (!lock && Terrain.enabled && !Terrain.VERIFY) {
            if (state == Blocks.AIR.defaultBlockState()) return true;
            if (state == Blocks.STONE.defaultBlockState() || state == Blocks.DEEPSLATE.defaultBlockState()
                    || state == Blocks.WATER.defaultBlockState()) return false;
        }
        return state.isEmpty();
    }
}
