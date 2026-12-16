package horizon.terrain.mixin;

import horizon.terrain.StatePlan;
import horizon.terrain.Terrain;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.blockpredicates.*;
import net.minecraft.world.level.levelgen.placement.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(StateTestingPredicate.class)
interface LeafMixin extends StatePlan.Leaf {
    @Accessor("offset") Vec3i horizon$offset();
    @Invoker("test") boolean horizon$test(BlockState state);
}

@Mixin(targets = "net.minecraft.world.level.levelgen.blockpredicates.CombiningPredicate")
interface GroupMixin extends StatePlan.Group {
    @Accessor("predicates") List<BlockPredicate> horizon$children();
}

@Mixin({EnvironmentScanPlacement.class, BlockPredicateFilter.class})
abstract class ScanMixin {
    @Unique private volatile StatePlan horizon$first, horizon$second;

    @Redirect(method = {"getPositions", "shouldPlace"}, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/blockpredicates/BlockPredicate;test("
                    + "Ljava/lang/Object;Ljava/lang/Object;)Z"))
    private boolean horizon$match(BlockPredicate node, Object world, Object position) {
        var level = (WorldGenLevel)world;
        var pos = (BlockPos)position;
        if (!Terrain.enabled || Terrain.VERIFY || level.getClass() != WorldGenRegion.class)
            return node.test(level, pos);
        var first = horizon$first;
        if (first != null && first.source() == node) return first.matches(level, pos);
        var second = horizon$second;
        if (second != null && second.source() == node) return second.matches(level, pos);
        var bound = StatePlan.bind(node);
        if (first == null) horizon$first = bound;
        else horizon$second = bound;
        return bound.matches(level, pos);
    }
}
