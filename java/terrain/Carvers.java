package horizon.terrain;

import java.util.*;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

/** Per-level opt-in, after both shared caches have been made thread-safe.
 * Unknown carver implementations stay on the original single writer. */
public final class Carvers {
    private static final Set<ServerLevel> ready = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile boolean biomeGuard;
    static final LongAdder concurrent = new LongAdder();

    public static boolean supported() {
        return GenerationPipeline.parallel() && ModList.get().getModContainerById("bettercaves")
                .map(mod -> mod.getModInfo().getVersion().toString().equals("26.1.2-NeoForge-4.1.2"))
                .orElse(false);
    }

    public static void guarded() {
        if (!biomeGuard) biomeGuard = true;
    }

    @SuppressWarnings("deprecation")
    public static synchronized void publish(ServerLevel level) {
        // This is called only after the level's controller has been installed
        // and its first carve has returned. The lock publishes it to readers.
        if (!biomeGuard || !supported()) return;
        // Registries also contain carvers from unrelated dimensions. Use
        // this generator's actual biome settings, as applyCarvers does.
        var generator = level.getChunkSource().getGenerator();
        var biomes = generator.getBiomeSource().possibleBiomes();
        if (biomes.isEmpty()) return;
        for (var biome : biomes) for (var configured : generator.getBiomeGenerationSettings(biome).getCarvers()) {
            String name = configured.value().worldCarver().getClass().getName();
            switch (name) {
                case "net.minecraft.world.level.levelgen.carver.CaveWorldCarver",
                     "net.minecraft.world.level.levelgen.carver.NetherWorldCarver",
                     "net.minecraft.world.level.levelgen.carver.CanyonWorldCarver",
                     "com.yungnickyoung.minecraft.bettercaves.worldgen.BetterCavesWorldCarver" -> {}
                default -> {
                    System.out.println("[Horizon terrain] serial carvers: " + name);
                    return;
                }
            }
        }
        ready.add(level);
        System.out.println("[Horizon terrain] parallel carvers: " + level.dimension());
    }

    static synchronized boolean available(ServerLevel level) {
        return ready.contains(level);
    }
}
