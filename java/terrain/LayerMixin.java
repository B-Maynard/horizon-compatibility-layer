package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.placement.CountOnEveryLayerPlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@SuppressWarnings("deprecation")
@Mixin(CountOnEveryLayerPlacement.class)
abstract class LayerMixin {
    @Shadow private static boolean isEmpty(BlockState state) { throw new AssertionError(); }

    @Shadow private static int findOnGroundYPosition(PlacementContext context, int x, int y, int z, int layer) {
        throw new AssertionError();
    }

    // All the reads in this search have the same X/Z. Resolve the dependency
    // once, then walk the sections directly. Never cache across placements.
    @Redirect(method = "getPositions", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/placement/CountOnEveryLayerPlacement;"
                    + "findOnGroundYPosition(Lnet/minecraft/world/level/levelgen/placement/PlacementContext;IIII)I"))
    private int horizon$column(PlacementContext context, int x, int y, int z, int layer) {
        if (Terrain.enabled && context.getClass() == PlacementContext.class
                && context.getLevel().getClass() == WorldGenRegion.class) {
            var chunk = context.getLevel().getChunk(x >> 4, z >> 4);
            int min = context.getMinY();
            if (chunk.getClass() == ProtoChunk.class && !chunk.isOutsideBuildHeight(y) && min == chunk.getMinY()) {
                int found = horizon$scan((ProtoChunk)chunk, x, y, z, min, layer);
                if (!Terrain.VERIFY) return found;
                int actual = findOnGroundYPosition(context, x, y, z, layer);
                if (found != actual) Terrain.disable("layer search mismatch");
                return actual;
            }
        }
        return findOnGroundYPosition(context, x, y, z, layer);
    }

    @Unique
    private static int horizon$scan(ProtoChunk chunk, int x, int y, int z, int min, int layer) {
        BlockState previous = chunk.getBlockState(new BlockPos(x, y, z));
        boolean empty = isEmpty(previous);
        while (y > min) {
            var section = chunk.getSection(chunk.getSectionIndex(--y));
            int bottom = Math.max(y & ~15, min);
            if (section.hasOnlyAir()) {
                previous = Blocks.AIR.defaultBlockState();
                empty = true;
            } else {
                for (int i = y; i >= bottom; i--) {
                    var state = section.getBlockState(x & 15, i & 15, z & 15);
                    // A vertical run of one immutable state contains no
                    // transition, regardless of whether it is water or stone.
                    if (state == previous) continue;
                    previous = state;
                    var block = state.getBlock();
                    boolean below = state.isAir() || block == Blocks.WATER || block == Blocks.LAVA;
                    if (empty && !below && block != Blocks.BEDROCK && layer-- == 0) return i + 1;
                    empty = below;
                }
            }
            y = bottom;
        }
        return Integer.MAX_VALUE;
    }
}
