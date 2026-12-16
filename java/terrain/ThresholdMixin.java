package horizon.terrain.mixin;

import horizon.terrain.*;
import java.util.Map;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets = "com.yungnickyoung.minecraft.bettercaves.worldgen.carver.CaveCarver", remap = false)
abstract class ThresholdMixin {
    @Shadow private Map<Integer, Float> generateThresholds(int top, int bottom, int cutoff) {
        throw new AssertionError();
    }

    @Unique private volatile Carvers.Thresholds horizon$last;

    // The pinned carver's settings are immutable. Both consumers in
    // carveColumn are read-only; publish all three bounds with the map.
    @Redirect(method = "carveColumn", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/yungnickyoung/minecraft/bettercaves/worldgen/carver/CaveCarver;"
                    + "generateThresholds(III)Ljava/util/Map;"))
    private Map<Integer, Float> horizon$thresholds(@Coerce Object carver, int top, int bottom, int cutoff) {
        if (!Terrain.enabled || !CaveCubes.SUPPORTED) return generateThresholds(top, bottom, cutoff);
        var last = horizon$last;
        if (last != null && last.top() == top && last.bottom() == bottom && last.cutoff() == cutoff) {
            if (!Terrain.VERIFY) return last.values();
            var actual = generateThresholds(top, bottom, cutoff);
            if (!actual.equals(last.values())) Terrain.disable("cave threshold mismatch");
            return actual;
        }
        var values = generateThresholds(top, bottom, cutoff);
        horizon$last = new Carvers.Thresholds(top, bottom, cutoff, values);
        return values;
    }
}
