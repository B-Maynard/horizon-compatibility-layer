package horizon.compat.trace;

import horizon.compat.FeatureSeed;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vary only the order of the copied list Minecraft feeds to its feature sorter.
 * Do not mutate the biome source, feature lists, registry or random seeds. */
@Mixin(FeatureSorter.class)
abstract class BiomeOrder {
    @ModifyVariable(method = "buildFeaturesPerStep", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static List<?> hc$biomes(List<?> input) {
        if (input.isEmpty()) return input;
        var sources = new ArrayList<Holder<?>>();
        for (Object source : input) {
            if (!(source instanceof Holder<?> holder)
                    || !holder.getRegisteredName().startsWith("the_bumblezone:")) return input;
            sources.add(holder);
        }
        System.out.println("[bz-input] " + sources.stream().map(Holder::getRegisteredName).toList());
        String preferred = System.getenv("HORIZON_TEST_BIOME");
        if (preferred == null) return input;
        sources.sort(Comparator.comparing(h -> h.getRegisteredName().equals(preferred) ? "" : h.getRegisteredName()));
        System.out.println("[bz-fixed] " + sources.stream().map(Holder::getRegisteredName).toList());
        return List.copyOf(sources);
    }
}

@Mixin(WorldgenRandom.class)
abstract class SeedTrace implements FeatureSeed {
    @Unique private long hc$base;
    @Unique private int hc$index;
    @Unique private int hc$step;

    @Inject(method = "setFeatureSeed", at = @At("HEAD"))
    private void hc$record(long seed, int index, int step, CallbackInfo call) {
        hc$base = seed;
        hc$index = index;
        hc$step = step;
    }

    public String hc$seedInputs() {
        return hc$base + " " + hc$index + " " + hc$step;
    }
}

@Mixin(PlacedFeature.class)
abstract class Bumblezone {
    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"))
    private void hc$observe(WorldGenLevel level, ChunkGenerator generator, RandomSource rng, BlockPos pos,
                            CallbackInfoReturnable<Boolean> call) {
        if (!(rng instanceof FeatureSeed seed) || !(level instanceof WorldGenRegion region)
                || region.getCenter().getChessboardDistance(71, 41) > 1
                || !region.getLevel().dimension().identifier().toString().equals("the_bumblezone:the_bumblezone")) return;
        var id = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).getKey((PlacedFeature)(Object)this);
        System.out.println("[bz-seed] " + region.getCenter().x() + "," + region.getCenter().z()
                + " " + id + " " + seed.hc$seedInputs());
    }
}
