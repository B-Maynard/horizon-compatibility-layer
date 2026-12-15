package horizon.terrain.mixin;

import horizon.terrain.*;
import java.util.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseChunk.class)
abstract class CellMixin implements BoundDensity.Cell, Interpolation.Owner {
    @Unique private final Interpolation horizon$cursor = new Interpolation();
    public Interpolation horizon$cursor() { return horizon$cursor; }

    @Shadow @Final private Blender blender;
    @Unique private SurfaceMemo horizon$levels;

    @Redirect(method = "<init>", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/RandomState;router()Lnet/minecraft/world/level/levelgen/NoiseRouter;"))
    private NoiseRouter horizon$router(RandomState state) {
        var router = state.router();
        if (Terrain.enabled && blender == Blender.empty() && (Object)state instanceof SurfaceMemo.Owner owner)
            horizon$levels = owner.horizon$surface();
        return router;
    }

    @Redirect(method = "computePreliminarySurfaceLevel", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/DensityFunction;compute("
                    + "Lnet/minecraft/world/level/levelgen/DensityFunction$FunctionContext;)D"))
    private double horizon$height(DensityFunction fn, DensityFunction.FunctionContext point, long key) {
        if (!Terrain.enabled || horizon$levels == null || !fn.getClass().getName().equals(
                "net.minecraft.world.level.levelgen.DensityFunctions$FindTopSurface")) return fn.compute(point);
        return horizon$levels.probe(key, fn, point);
    }

    @Shadow @Final private int cellWidth, cellHeight;
    @Shadow private boolean interpolating, fillingCell;
    @Shadow private int arrayIndex;

    // Nodes are bound to a NoiseChunk once. Don't intercept unrelated density
    // samples, splice anything into the global registries or touch other sizes.
    @Inject(method = "wrapNew", at = @At("RETURN"), cancellable = true, require = 0)
    private void horizon$bind(DensityFunction original, CallbackInfoReturnable<DensityFunction> result) {
        if (Terrain.enabled && cellWidth == 4 && (cellHeight == 4 || cellHeight == 8)
                && result.getReturnValue() instanceof BoundDensity.Binary node) {
            DensityFunction plan = BoundDensity.match(node, this, cellHeight * 16);
            if (plan != null) result.setReturnValue(plan);
        }
    }

    @Override
    public boolean horizon$filling() { return interpolating && fillingCell; }

    @Override
    public int horizon$index() { return arrayIndex; }

    @Override
    public void horizon$finish(int last, int n) {
        // forIndex stores the index; fillAllDirectly increments it after
        // each sample, leaving n if the MIN right branch was never visited.
        ((NoiseChunk)(Object)this).forIndex(Math.min(last, n - 1));
        arrayIndex = last;
    }

    @Redirect(method = "updateForY", require = 1, at = @At(value = "INVOKE",
            target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
    private Iterator<?> horizon$y(List<?> list, int block, double delta) {
        return horizon$cursor.y(list, delta);
    }

    @Redirect(method = "updateForX", require = 1, at = @At(value = "INVOKE",
            target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
    private Iterator<?> horizon$x(List<?> list, int block, double delta) {
        return horizon$cursor.x(list, delta);
    }

    @Redirect(method = "updateForZ", require = 1, at = @At(value = "INVOKE",
            target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
    private Iterator<?> horizon$z(List<?> list, int block, double delta) {
        return horizon$cursor.z(list, delta);
    }
}
