package horizon.terrain;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

/** Immutable face properties only. Shapes, tags and support blocks remain live. */
public final class VeinPlacement {
    private static final Reference2IntOpenHashMap<BlockState> FACES = new Reference2IntOpenHashMap<>();
    static final LongAdder comparisons = new LongAdder();

    // The source mask is a snapshot in vanilla, even when a placement
    // changes the source block. Order is significant; do not deduplicate
    // reverse pairs, which may succeed after a write.
    public record Path(Direction from, Direction to, long same, long plane, long corner) {}
    private static final Path[][] PATHS = new Path[65][];

    public static Path[] paths(int mask, boolean other) { return PATHS[other ? 64 : mask]; }

    static {
        var directions = Direction.stream().toArray(Direction[]::new);
        for (int mask = 0; mask < PATHS.length; mask++) {
            var paths = new ArrayList<Path>();
            for (var from : directions) {
                int a = from.ordinal();
                if (mask != 64 && (mask & (1 << a)) == 0) continue;
                for (var to : directions) {
                    int b = to.ordinal();
                    if (from.getAxis() == to.getAxis() || (mask & (1 << b)) != 0) continue;
                    long corner = 1L << (12 + 6 * Math.min(a, b) + Math.max(a, b));
                    paths.add(new Path(from, to, 1L << b, 1L << (6 + b), corner));
                }
            }
            PATHS[mask] = paths.toArray(Path[]::new);
        }
        FACES.defaultReturnValue(-1);
        for (var state : Blocks.SCULK_VEIN.getStateDefinition().getPossibleStates()) {
            int mask = 0;
            for (var side : Direction.values())
                if (MultifaceBlock.hasFace(state, side)) mask |= 1 << side.ordinal();
            FACES.put(state, mask);
        }
    }

    public static int faces(BlockState state) { return FACES.getInt(state); }

    public static boolean test(VeinChecks checks, SculkVeinBlock vein, LevelAccessor level, BlockPos source,
                               BlockPos target, Direction face, BlockState state) {
        boolean air = state == Blocks.AIR.defaultBlockState() || state == Blocks.CAVE_AIR.defaultBlockState();
        int mask = air ? 0 : faces(state);
        if (mask < 0 || !Terrain.enabled)
            return original(checks, vein, level, source, target, face, state);
        boolean result = (mask & (1 << face.ordinal())) == 0 && supported(level, source, target, face, state);
        if (((target.asLong() ^ (target.asLong() >>> 32)) * 0x9e3779b97f4a7c15L >>> 55) != 0) return result;
        boolean expected = original(checks, vein, level, source, target, face, state);
        comparisons.increment();
        if (result != expected) Terrain.disable("sculk placement mismatch");
        return expected;
    }

    private static boolean original(VeinChecks checks, SculkVeinBlock vein, LevelAccessor level, BlockPos source,
                                    BlockPos target, Direction face, BlockState state) {
        return checks.stateCanBeReplaced(level, source, target, face, state)
                && vein.isValidStateForPlacement(level, state, target, face);
    }

    private static boolean supported(LevelAccessor level, BlockPos source, BlockPos target, Direction face,
                                     BlockState state) {
        // Both vanilla predicates fetch this neighbor. Share the read, not its result across attempts.
        var neighbor = target.relative(face);
        var base = level.getBlockState(neighbor);
        var block = base.getBlock();
        // A cave full of air and veins rejects most support probes. Neither
        // air nor a vanilla vein supplies a collision or support face.
        if (block == Blocks.AIR || block == Blocks.CAVE_AIR || block == Blocks.SCULK_VEIN
                || block == Blocks.SCULK || block == Blocks.SCULK_CATALYST || block == Blocks.MOVING_PISTON)
            return false;
        if (source.distManhattan(target) == 2) {
            var between = source.relative(face.getOpposite());
            if (level.getBlockState(between).isFaceSturdy(level, between, face)) return false;
        }
        var fluid = state.getFluidState();
        return (fluid.isEmpty() || fluid.is(Fluids.WATER)) && !state.is(BlockTags.FIRE)
                && MultifaceBlock.canAttachTo(level, face, neighbor, base);
    }
}
