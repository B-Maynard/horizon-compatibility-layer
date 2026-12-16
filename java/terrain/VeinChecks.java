package horizon.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** The vanilla vein config exposes the predicate publicly, its base class does not. */
public interface VeinChecks {
    boolean stateCanBeReplaced(BlockGetter level, BlockPos source, BlockPos target, Direction face, BlockState state);
}
