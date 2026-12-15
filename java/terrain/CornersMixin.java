package horizon.terrain.mixin;

import horizon.terrain.*;
import org.spongepowered.asm.mixin.injection.*;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.*;

@Mixin(targets = "net.minecraft.world.level.levelgen.NoiseChunk$NoiseInterpolator")
abstract class CornersMixin implements CavePlan.Corners, Interpolation.Sample, SliceMemo.Key {
    @Unique private Object horizon$marker;
    public Object horizon$source() { return horizon$marker; }
    public void horizon$source(Object source) {
        if (horizon$marker == null) horizon$marker = source;
    }

    @Shadow private double value;
    @Shadow private void updateForY(double y) { throw new AssertionError(); }
    @Shadow private void updateForX(double x) { throw new AssertionError(); }
    @Shadow private void updateForZ(double z) { throw new AssertionError(); }

    @Override public double horizon$evaluate(double y, double x, double z) {
        updateForY(y);
        updateForX(x);
        updateForZ(z);
        return value;
    }

    // Only the post-fill scalar path reads value. Cell arrays still use
    // Minecraft's direct XYZ interpolation or the matched native kernel.
    @Redirect(method = "compute", require = 1, at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/level/levelgen/NoiseChunk$NoiseInterpolator;value:D"))
    private double horizon$read(@Coerce Object self) {
        return (Object)this$0 instanceof Interpolation.Owner owner ? owner.horizon$cursor().read(this, value) : value;
    }

    @Shadow @Final private NoiseChunk this$0;
    @Shadow private double noise000, noise100, noise010, noise110;
    @Shadow private double noise001, noise101, noise011, noise111;

    @Override
    public NoiseChunk horizon$owner() { return this$0; }

    @Override
    public void horizon$copy(double[] a, int i) {
        a[i] = noise000; a[i+1] = noise100; a[i+2] = noise010; a[i+3] = noise110;
        a[i+4] = noise001; a[i+5] = noise101; a[i+6] = noise011; a[i+7] = noise111;
    }
}
