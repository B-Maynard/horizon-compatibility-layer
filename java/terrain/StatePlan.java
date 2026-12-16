package horizon.terrain;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;

/** An immutable tree of vanilla tests on the same block. Do not retain
 * the state or tag membership: the previous placement may have changed it. */
public record StatePlan(BlockPredicate source, Predicate<BlockState> test) {
    public interface Leaf {
        Vec3i horizon$offset();
        boolean horizon$test(BlockState state);
    }
    public interface Group { List<BlockPredicate> horizon$children(); }
    static final LongAdder checks = new LongAdder();
    private static final String PREFIX = "net.minecraft.world.level.levelgen.blockpredicates.";

    public static StatePlan bind(BlockPredicate source) {
        try {
            if (source instanceof Group) return new StatePlan(source, compile(source, 0));
        } catch (ReflectiveOperationException | RuntimeException incompatible) {
            // Keep vanilla behavior for unknown layouts.
        }
        return new StatePlan(source, null);
    }

    private static Predicate<BlockState> compile(BlockPredicate node, int depth)
            throws ReflectiveOperationException {
        if (depth > 12) return null;
        return switch (node.getClass().getName()) {
            case PREFIX + "MatchingBlocksPredicate", PREFIX + "MatchingBlockTagPredicate",
                 PREFIX + "MatchingFluidsPredicate", PREFIX + "SolidPredicate", PREFIX + "ReplaceablePredicate" ->
                node instanceof Leaf leaf && Vec3i.ZERO.equals(leaf.horizon$offset()) ? leaf::horizon$test : null;
            case PREFIX + "NotPredicate" -> {
                var child = compile((BlockPredicate)BoundDensity.field(node, "predicate"), depth + 1);
                yield child == null ? null : child.negate();
            }
            case PREFIX + "AllOfPredicate", PREFIX + "AnyOfPredicate" -> {
                var children = ((Group)node).horizon$children();
                if (children.isEmpty() || children.size() > 12 || !(children instanceof ImmutableList<?>)
                        && !children.getClass().getName().startsWith("java.util.ImmutableCollections$List")) yield null;
                boolean all = node.getClass().getName().equals(PREFIX + "AllOfPredicate");
                Predicate<BlockState> tree = null;
                for (var child : children) {
                    var next = compile(child, depth + 1);
                    if (next == null) yield null;
                    tree = tree == null ? next : all ? tree.and(next) : tree.or(next);
                }
                yield tree;
            }
            default -> null;
        };
    }

    public boolean matches(WorldGenLevel level, BlockPos pos) {
        if (test == null) return source.test(level, pos);
        boolean result = test.test(level.getBlockState(pos));
        long key = pos.asLong();
        if (((key ^ (key >>> 32)) * 0x9e3779b97f4a7c15L >>> 54) != 0) return result;
        boolean expected = source.test(level, pos);
        checks.increment();
        if (result != expected) Terrain.disable("placement predicate mismatch");
        return expected;
    }
}
