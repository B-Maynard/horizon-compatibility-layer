package horizon.terrain.mixin;

import horizon.terrain.SurfaceMemo;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.*;

@Mixin(RandomState.class)
abstract class RouterMixin implements SurfaceMemo.Owner {
    @Unique private final SurfaceMemo horizon$memo = new SurfaceMemo();
    public SurfaceMemo horizon$surface() { return horizon$memo; }
}
