package horizon.terrain.mixin;

import horizon.terrain.*;
import java.util.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseChunk.class)
abstract class CellMixin implements BoundDensity.Cell, Interpolation.Owner {
    @Unique private final Interpolation horizon$cursor = new Interpolation();
    public Interpolation horizon$cursor() { return horizon$cursor; }

    // wrapNew returns these immutable records unchanged (or simply unwraps
    // a holder). Hashing every nested spline on every visit is unnecessary.
    // Preserve the original equality map for markers, all possible bound
    // plans and unknown mods, which can depend on shared object identity.
    @Invoker("wrapNew") protected abstract DensityFunction horizon$wrapNew(DensityFunction key);

    // ModernFix replaces computeIfAbsent with separate get and put calls.
    // Intercept the binding decision, not one map implementation.
    @Inject(method = "wrap", at = @At("HEAD"), cancellable = true, require = 0)
    private void horizon$wrap(DensityFunction key, CallbackInfoReturnable<DensityFunction> result) {
        if (!Terrain.enabled || Terrain.VERIFY) return;
        if (key instanceof BoundDensity.Binary node && !BoundDensity.candidate(node)) {
            result.setReturnValue(horizon$wrapNew(key));
            return;
        }
        switch (key.getClass().getName()) {
            case "net.minecraft.world.level.levelgen.DensityFunctions$HolderHolder",
                 "net.minecraft.world.level.levelgen.DensityFunctions$Spline",
                 "net.minecraft.world.level.levelgen.DensityFunctions$RangeChoice",
                 "net.minecraft.world.level.levelgen.DensityFunctions$MulOrAdd",
                 "net.minecraft.world.level.levelgen.DensityFunctions$Mapped",
                 "net.minecraft.world.level.levelgen.DensityFunctions$Clamp" ->
                    result.setReturnValue(horizon$wrapNew(key));
        }
    }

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

    @Shadow @Final private int cellCountY, cellNoiseMinY, cellCountXZ;
    @Shadow @Final private List<?> interpolators;
    @Shadow private int cellStartBlockX, cellStartBlockZ, cellStartBlockY, inCellY;
    @Shadow private long interpolationCounter;
    @Unique private boolean horizon$bound;
    @Unique private SliceMemo horizon$slices;
    @Unique private SliceMemo.Column horizon$known;
    @Unique private int horizon$next;
    @Unique private long horizon$start;
    @Unique private double[] horizon$values;

    // Each column is the whole ordered sequence of interpolators, not
    // independently cached subexpressions. Keep vanilla's outer loop and
    // arrayInterpolationCounter: CacheOnce entries expire at the same point.
    @Redirect(method = "fillSlice", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/NoiseChunk$NoiseInterpolator;fillArray("
                    + "[DLnet/minecraft/world/level/levelgen/DensityFunction$ContextProvider;)V"))
    private void horizon$column(@Coerce Object target, double[] out, DensityFunction.ContextProvider context) {
        var fn = (DensityFunction)target;
        if (!horizon$bound) {
            horizon$bound = true;
            if (Terrain.enabled && horizon$levels != null && (cellCountXZ == 1 || cellCountXZ == 4)
                    && cellWidth == 4
                    && horizon$levels.slices.matches(interpolators, cellNoiseMinY, cellHeight, cellCountY + 1))
                horizon$slices = horizon$levels.slices;
        }
        int x = cellStartBlockX, z = cellStartBlockZ;
        if (horizon$slices == null || !Terrain.enabled) {
            fn.fillArray(out, context);
            return;
        }
        if (target == interpolators.getFirst()) {
            // Structure height probes fill one cell instead of a whole
            // chunk. Reuse those samples even away from chunk edges, but
            // don't evict useful entries for one-off interior columns.
            horizon$known = horizon$slices.get(x, z);
            horizon$start = interpolationCounter;
            horizon$next = 0;
            boolean record = horizon$known == null
                    ? cellCountXZ == 1 || (x & 15) == 0 || (z & 15) == 0
                    : horizon$slices.shouldCheck();
            horizon$values = record ? new double[out.length * interpolators.size()] : null;
        }
        var known = horizon$known;
        if (known == null && horizon$values == null) {
            fn.fillArray(out, context);
            return;
        }
        if (horizon$values != null) {
            fn.fillArray(out, context);
            System.arraycopy(out, 0, horizon$values, horizon$next, out.length);
        } else {
            System.arraycopy(known.samples(), horizon$next, out, 0, out.length);
        }
        horizon$next += out.length;
        if (target != interpolators.getLast()) return;
        if (horizon$values != null) {
            var column = new SliceMemo.Column(x, z, horizon$values, interpolationCounter - horizon$start,
                    cellStartBlockY, inCellY, arrayIndex);
            if (known == null) horizon$slices.put(column);
            else horizon$slices.compare(known, column);
        } else {
            interpolationCounter += known.steps();
            cellStartBlockY = known.y();
            inCellY = known.offset();
            arrayIndex = known.index();
        }
        horizon$known = null;
        horizon$values = null;
    }

    @Shadow @Final private int cellWidth, cellHeight;
    @Shadow private boolean interpolating, fillingCell;
    @Shadow private int arrayIndex;

    // Nodes are bound to a NoiseChunk once. Don't intercept unrelated density
    // samples, splice anything into the global registries or touch other sizes.
    @Inject(method = "wrapNew", at = @At("RETURN"), cancellable = true, require = 0)
    private void horizon$bind(DensityFunction original, CallbackInfoReturnable<DensityFunction> result) {
        if (Terrain.enabled && result.getReturnValue() == original) {
            var leaf = PlanarNoise.bind(original, this);
            if (leaf != original) result.setReturnValue(leaf);
        }
        if (Terrain.enabled && result.getReturnValue() instanceof BlendedNoise noise) {
            var plan = BlendedPlan.bind(noise);
            if (plan != noise) result.setReturnValue(plan);
        }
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
