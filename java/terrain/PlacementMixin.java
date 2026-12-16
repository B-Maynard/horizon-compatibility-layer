package horizon.terrain.mixin;

import horizon.terrain.PlacementWalk;
import horizon.terrain.Terrain;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.placement.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(PlacedFeature.class)
abstract class PlacementMixin {
    @Shadow @Final private List<PlacementModifier> placement;

    // Preserve the original terminal consumer, including hooks on feature
    // placement. Nothing in the lazy stream has run before this point.
    @Redirect(method = "placeWithContext", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"))
    private void horizon$visit(Stream<BlockPos> stream, Consumer<BlockPos> visit, PlacementContext context,
                               RandomSource random, BlockPos origin) {
        if (Terrain.enabled && !Terrain.VERIFY && context.getLevel().getClass() == WorldGenRegion.class
                && PlacementWalk.supported(placement)) {
            PlacementWalk.run(placement, context, random, origin, visit);
        } else stream.forEach(visit);
    }
}

@Mixin(PlacementFilter.class)
interface FilterMixin extends PlacementWalk.Filter {
    @Invoker("shouldPlace") boolean horizon$accept(PlacementContext context, RandomSource random, BlockPos pos);
}

@Mixin(RepeatingPlacement.class)
interface CountMixin extends PlacementWalk.Count {
    @Invoker("count") int horizon$count(RandomSource random, BlockPos pos);
}

@Mixin(RandomOffsetPlacement.class)
interface OffsetMixin extends PlacementWalk.Offset {
    @Accessor("xzSpread") IntProvider horizon$xz();
    @Accessor("ySpread") IntProvider horizon$y();
}

@Mixin(HeightRangePlacement.class)
interface RangeMixin extends PlacementWalk.Range {
    @Accessor("height") HeightProvider horizon$height();
}

@Mixin(HeightmapPlacement.class)
interface MapHeightMixin extends PlacementWalk.Surface {
    @Accessor("heightmap") Heightmap.Types horizon$heightmap();
}
