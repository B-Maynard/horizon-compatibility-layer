package horizon.terrain.mixin;

import horizon.terrain.FastDeflate;
import horizon.terrain.GenerationPipeline;
import horizon.terrain.Terrain;
import java.io.OutputStream;
import java.util.zip.DeflaterOutputStream;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(RegionFileVersion.class)
abstract class SaveMixin {
    // Only the vanilla DEFLATE writer. Leave other codecs, network
    // compression, flush/close and all filesystem barriers unchanged.
    @Redirect(method = "lambda$static$3", require = 0,
            at = @At(value = "NEW", target = "java/util/zip/DeflaterOutputStream"))
    private static DeflaterOutputStream horizon$compress(OutputStream stream) {
        return Terrain.enabled && GenerationPipeline.parallel()
                ? new FastDeflate(stream) : new DeflaterOutputStream(stream);
    }
}
