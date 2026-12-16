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
    // A mixed pack makes the same interface call site see single-value,
    // linear, hashed and global palettes. Give the JIT monomorphic targets
    // for the common cases without keeping a stale copy of mutable storage.
    @Redirect(method = "get(I)Ljava/lang/Object;", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/Palette;valueFor(I)Ljava/lang/Object;"))
    private Object horizon$value(Palette<?> source, int id) {
        if (Terrain.enabled && !Terrain.VERIFY) {
            if (source instanceof LinearPalette<?> linear) return linear.valueFor(id);
            if (source instanceof HashMapPalette<?> hashed) return hashed.valueFor(id);
            if (source instanceof SingleValuePalette<?> single) return single.valueFor(id);
        }
        return source.valueFor(id);
    }

    // A zero-bit storage has exactly one repeated index. Register it just
    // as the general encoder would, without unpacking and scanning zeros.
    @Inject(method = "reencodeContents", at = @At("HEAD"), require = 0, cancellable = true)
    private static <T> void horizon$uniform(BitStorage storage, Palette<T> source, Palette<T> target,
                                            CallbackInfoReturnable<int[]> result) {
        if (!Terrain.enabled || Terrain.VERIFY || storage.getSize() == 0) return;
        // Vanilla pack() builds a fresh hash palette. Resolve each used
        // source ID once in encounter order, not once per consecutive run.
        // Do not change unpacking into a global palette or modded codecs.
        if (storage.getClass() == SimpleBitStorage.class && storage.getBits() <= 8
                && target.getClass() == HashMapPalette.class && target.getSize() == 0
                && (source.getClass() == LinearPalette.class || source.getClass() == HashMapPalette.class)) {
            int[] keys = new int[storage.getSize()];
            storage.unpack(keys);
            int[] remap = new int[1 << storage.getBits()];
            var resize = PaletteResize.<T>noResizeExpected();
            for (int i = 0; i < keys.length; i++) {
                int key = keys[i];
                if (remap[key] == 0) remap[key] = target.idFor(source.valueFor(key), resize) + 1;
                keys[i] = remap[key] - 1;
            }
            result.setReturnValue(keys);
            return;
        }
        if (storage.getClass() != ZeroBitStorage.class) return;
        int id = target.idFor(source.valueFor(0), PaletteResize.noResizeExpected());
        int[] keys = new int[storage.getSize()];
        if (id != 0) Arrays.fill(keys, id);
        result.setReturnValue(keys);
    }
}
