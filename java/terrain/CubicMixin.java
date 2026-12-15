package horizon.terrain.mixin;

import horizon.terrain.CubicMemo;
import horizon.terrain.Terrain;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets = "com.yungnickyoung.minecraft.yungsapi.noise.FastNoise", remap = false)
abstract class CubicMixin {
    @Shadow private float SingleCubic(int seed, float x, float y, float z) { throw new AssertionError(); }
    @Shadow private static int FastFloor(float v) { throw new AssertionError(); }
    @Shadow private static float ValCoord3D(int seed, int x, int y, int z) { throw new AssertionError(); }
    @Shadow private static float CubicLerp(float a, float b, float c, float d, float t) { throw new AssertionError(); }

    // Reuse the horizontal part of the 4x4x4 cubic stencil as the sampler
    // climbs a column. Use the mod's own hash, rounding and interpolation.
    @Redirect(method = "SingleCubicFractalRigidMulti(FFF)F", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/yungnickyoung/minecraft/yungsapi/noise/FastNoise;SingleCubic(IFFF)F"))
    private float horizon$cubic(@Coerce Object self, int seed, float x, float y, float z) {
        if (!Terrain.enabled || !CubicMemo.SUPPORTED || self != this) return SingleCubic(seed, x, y, z);
        int ix = FastFloor(x), iy = FastFloor(y), iz = FastFloor(z);
        CubicMemo cache = CubicMemo.get(seed, x, iz);
        float[] values = cache.plane;
        for (int row = -1; row <= 2; row++) {
            int v = iy + row, slot = v & 3;
            if ((cache.valid & (1 << slot)) != 0 && cache.rows[slot] == v) continue;
            for (int col = 0; col < 4; col++) {
                int w = iz + col - 1;
                values[col * 4 + slot] = CubicLerp(ValCoord3D(seed, ix - 1, v, w), ValCoord3D(seed, ix, v, w),
                        ValCoord3D(seed, ix + 1, v, w), ValCoord3D(seed, ix + 2, v, w), x - ix);
            }
            cache.rows[slot] = v;
            cache.valid |= 1 << slot;
        }
        float k = y - iy;
        float sample = CubicLerp(horizon$alongY(values, 0, iy, k), horizon$alongY(values, 4, iy, k),
                horizon$alongY(values, 8, iy, k), horizon$alongY(values, 12, iy, k), z - iz) * (8f / 27f);
        if (!Terrain.VERIFY && (cache.calls++ & 1023) != 0) return sample;
        float original = SingleCubic(seed, x, y, z);
        CubicMemo.checked.increment();
        if (Float.floatToRawIntBits(original) != Float.floatToRawIntBits(sample))
            Terrain.disable("cubic noise mismatch");
        return original;
    }

    @Unique
    private static float horizon$alongY(float[] v, int i, int y, float t) {
        return CubicLerp(v[i + ((y - 1) & 3)], v[i + (y & 3)], v[i + ((y + 1) & 3)], v[i + ((y + 2) & 3)], t);
    }
}
