package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import horizon.terrain.GenerationPipeline;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LevelChunkSection.class)
abstract class SectionMixin {
    // Empty fluid is by far the most common case in noise and surface writes.
    // Keep the game's normal behavior for anything other than that singleton.
    @Redirect(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)"
            + "Lnet/minecraft/world/level/block/state/BlockState;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;isEmpty()Z"))
    private boolean horizon$dry(FluidState fluid) {
        return Terrain.enabled && !Terrain.VERIFY && fluid == Fluids.EMPTY.defaultFluidState() || fluid.isEmpty();
    }

    // Avoid three registry lookups per state for common terrain writes.
    // Leave custom blocks and locked edits outside the pipeline to NeoForge.
    @Redirect(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)"
            + "Lnet/minecraft/world/level/block/state/BlockState;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isEmpty()Z"))
    private boolean horizon$empty(BlockState state, int x, int y, int z, BlockState replacement, boolean lock) {
        if (Terrain.enabled && !Terrain.VERIFY && (!lock || GenerationPipeline.writing())) {
            if (state == Blocks.AIR.defaultBlockState()) return true;
            if (state == Blocks.STONE.defaultBlockState() || state == Blocks.DEEPSLATE.defaultBlockState()
                    || state == Blocks.WATER.defaultBlockState() || state == Blocks.ANDESITE.defaultBlockState()
                    || state == Blocks.DIORITE.defaultBlockState() || state == Blocks.GRANITE.defaultBlockState()
                    || state == Blocks.SCULK.defaultBlockState() || state == Blocks.COBBLESTONE.defaultBlockState()
                    || state == Blocks.CALCITE.defaultBlockState()) return false;
        }
        return state.isEmpty();
    }
}
