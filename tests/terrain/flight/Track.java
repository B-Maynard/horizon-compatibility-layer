package horizon.flight;

import com.mojang.authlib.GameProfile;
import java.util.*;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Replay player distance updates at a fixed pace even when generation falls
 * behind. No socket, synchronous loads, route prefetch or client rendering. */
@Mod("horizonflighttest")
@EventBusSubscriber(modid = "horizonflighttest")
public final class Track {
    private static final boolean DIAGONAL = Boolean.getBoolean("horizon.trackDiagonal");
    private static final int X = 625, Z = 625, DISTANCE = DIAGONAL ? 80 : 48;
    private static final ChunkPos ORIGIN = new ChunkPos(X, Z);
    private static int x, z, missingNearby;
    private static final int PERIOD = Integer.getInteger("horizon.trackPeriod", 10);
    private static int ticks, elapsed, moved, misses, longest, streak;
    private static long previous, maxInterval, started;
    private static ServerPlayer probe;
    private static SectionPos pos;

    private static boolean loaded(ServerChunkCache cache, int x, int z) {
        return cache.chunkMap.getChunkToSend(new ChunkPos(X + x, Z + z).pack()) != null;
    }

    private static boolean ready(ServerChunkCache cache, int radius) {
        for (int i = -radius; i <= radius; i++)
            for (int j = -radius; j <= radius; j++)
                if (!loaded(cache, x + i, z + j)) return false;
        return true;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (++ticks < 200 || moved > DISTANCE) return;
        var server = event.getServer();
        var level = server.overworld();
        var cache = level.getChunkSource();
        var manager = cache.chunkMap.getDistanceManager();
        if (ticks == 200) {
            System.out.println("[Horizon flight] warmup");
            // A real login can find the spawn chunk already FULL even
            // though the surrounding view hasn't been generated yet.
            if (DIAGONAL) cache.addTicketWithRadius(TicketType.PLAYER_LOADING, ORIGIN, 0);
        }
        if (probe == null) {
            if (DIAGONAL) {
                if (cache.getChunkNow(X, Z) == null) return;
                cache.removeTicketWithRadius(TicketType.PLAYER_LOADING, ORIGIN, 0);
            }
            probe = new ServerPlayer(server, level, new GameProfile(new UUID(0, 818), "HorizonProbe"),
                    ClientInformation.createDefault());
            pos = SectionPos.of(X, 16, Z);
            manager.addPlayer(pos, probe);
            return;
        }
        long now = System.nanoTime();
        if (started == 0) {
            if (!ready(cache, DIAGONAL ? 1 : 7)) return;
            previous = started = now;
            System.out.println("[Horizon flight] started");
            return;
        }
        maxInterval = Math.max(maxInterval, now - previous);
        previous = now;
        if (++elapsed % PERIOD == 0 && moved < DISTANCE) {
            manager.removePlayer(pos, probe);
            // Cross X and Z boundaries separately, as on an oblique flight.
            if (DIAGONAL && (moved % 5 == 1 || moved % 5 == 3)) z++;
            else x++;
            moved++;
            pos = SectionPos.of(X + x, 16, Z + z);
            manager.addPlayer(pos, probe);
            for (int i = -1; i <= 1; i++)
                for (int j = -1; j <= 1; j++)
                    if (!loaded(cache, x + i, z + j)) missingNearby++;
            if (!loaded(cache, x, z)) {
                misses++;
                System.out.println("[Horizon track] late step=" + moved);
                longest = Math.max(longest, ++streak);
            } else streak = 0;
        }
        if (moved == DISTANCE && ready(cache, 7)) {
            System.out.printf(Locale.ROOT, "[Horizon track] missing=%d longest_run=%d longest_tick_ms=%.3f elapsed_ms=%.3f period_ticks=%d diagonal=%b missing_3x3=%d%n",
                    misses, longest, maxInterval / 1e6, (now - started) / 1e6, PERIOD, DIAGONAL, missingNearby);
            manager.removePlayer(pos, probe);
            probe = null;
            moved++;
            System.out.println("[Horizon flight] finished");
        }
    }
}
