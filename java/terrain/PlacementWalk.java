package horizon.terrain;

import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.placement.*;

/** Traverse a known vanilla flatMap chain without creating a new Stream
 * per attempt. Never buffer positions: each placement can affect the next
 * predicate, heightmap and RNG draw. */
public final class PlacementWalk {
    public interface Filter {
        boolean horizon$accept(PlacementContext context, RandomSource random, BlockPos pos);
    }
    public interface Count { int horizon$count(RandomSource random, BlockPos pos); }
    public interface Offset {
        IntProvider horizon$xz();
        IntProvider horizon$y();
    }
    public interface Range { HeightProvider horizon$height(); }
    public interface Surface { Heightmap.Types horizon$heightmap(); }
    static final LongAdder walks = new LongAdder();

    @SuppressWarnings("deprecation")
    public static boolean supported(List<PlacementModifier> steps) {
        if (steps.size() < 2 || steps.size() > 12) return false;
        for (var step : steps) {
            var type = step.getClass();
            if (type == InSquarePlacement.class || type == EnvironmentScanPlacement.class
                    || type == CountOnEveryLayerPlacement.class
                    || type == RandomOffsetPlacement.class && step instanceof Offset
                    || type == CountPlacement.class && step instanceof Count
                    || type == HeightRangePlacement.class && step instanceof Range
                    || type == HeightmapPlacement.class && step instanceof Surface) continue;
            if (step instanceof Filter && (type == BiomeFilter.class || type == BlockPredicateFilter.class
                    || type == RarityFilter.class || type == SurfaceWaterDepthFilter.class)) continue;
            return false;
        }
        return true;
    }

    public static void run(List<PlacementModifier> steps, PlacementContext context,
                           RandomSource random, BlockPos pos, Consumer<BlockPos> visit) {
        walks.increment();
        next(steps, 0, context, random, pos, visit);
    }

    private static void next(List<PlacementModifier> steps, int i, PlacementContext context,
                             RandomSource random, BlockPos pos, Consumer<BlockPos> visit) {
        while (i < steps.size()) {
            var step = steps.get(i++);
            if (step instanceof Count count) {
                int n = count.horizon$count(random, pos);
                for (int k = 0; k < n; k++) next(steps, i, context, random, pos, visit);
                return;
            }
            if (step instanceof Filter filter) {
                if (!filter.horizon$accept(context, random, pos)) return;
            } else if (step instanceof Offset offset) {
                int x = pos.getX() + offset.horizon$xz().sample(random);
                int y = pos.getY() + offset.horizon$y().sample(random);
                int z = pos.getZ() + offset.horizon$xz().sample(random);
                pos = new BlockPos(x, y, z);
            } else if (step instanceof Range range) {
                pos = pos.atY(range.horizon$height().sample(random, context));
            } else if (step instanceof Surface surface) {
                int x = pos.getX(), z = pos.getZ();
                int y = context.getHeight(surface.horizon$heightmap(), x, z);
                if (y <= context.getMinY()) return;
                pos = new BlockPos(x, y, z);
            } else if (step.getClass() == InSquarePlacement.class) {
                int x = random.nextInt(16) + pos.getX();
                int z = random.nextInt(16) + pos.getZ();
                pos = new BlockPos(x, pos.getY(), z);
            } else {
                // Scans may emit mutable positions. Preserve flatMap's
                // depth-first consumption and close the substream even
                // when a later step throws.
                int remaining = i;
                try (var positions = step.getPositions(context, random, pos)) {
                    positions.sequential().forEach(p -> next(steps, remaining, context, random, p, visit));
                }
                return;
            }
        }
        visit.accept(pos);
    }
}
