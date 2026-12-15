package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import java.util.Arrays;
import net.minecraft.util.*;
import net.minecraft.world.level.chunk.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PalettedContainer.class)
abstract class UniformMixin {
    // A zero-bit storage has exactly one repeated index. Register it just
    // as the general encoder would, without unpacking and scanning zeros.
    @Inject(method = "reencodeContents", at = @At("HEAD"), require = 0, cancellable = true)
    private static <T> void horizon$uniform(BitStorage storage, Palette<T> source, Palette<T> target,
                                            CallbackInfoReturnable<int[]> result) {
        if (!Terrain.enabled || Terrain.VERIFY || storage.getClass() != ZeroBitStorage.class || storage.getSize() == 0) return;
        int id = target.idFor(source.valueFor(0), PaletteResize.noResizeExpected());
        int[] keys = new int[storage.getSize()];
        if (id != 0) Arrays.fill(keys, id);
        result.setReturnValue(keys);
    }
}
