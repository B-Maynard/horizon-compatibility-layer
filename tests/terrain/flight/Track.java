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
 * behind. No socket, synchronous loads, prefetch tickets or client rendering. */
@Mod("horizonflighttest")
@EventBusSubscriber(modid = "horizonflighttest")
public final class Track {
    private static final int X = 625, Z = 625, DISTANCE = 48;
    private static final int PERIOD = Integer.getInteger("horizon.trackPeriod", 10);
    private static int ticks, elapsed, moved, misses, longest, streak;
    private static long previous, maxInterval, started;
    private static ServerPlayer probe;
    private static SectionPos pos;

    private static boolean loaded(ServerChunkCache cache, int x, int z) {
        return cache.chunkMap.getChunkToSend(new ChunkPos(X + x, Z + z).pack()) != null;
    }

    private static boolean ready(ServerChunkCache cache, int x) {
        for (int i = -7; i <= 7; i++)
            for (int j = -7; j <= 7; j++)
                if (!loaded(cache, x + i, j)) return false;
        return true;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (++ticks < 200 || moved > DISTANCE) return;
        var server = event.getServer();
        var level = server.overworld();
        var cache = level.getChunkSource();
        var manager = cache.chunkMap.getDistanceManager();
        if (probe == null) {
            probe = new ServerPlayer(server, level, new GameProfile(new UUID(0, 818), "HorizonProbe"),
                    ClientInformation.createDefault());
            pos = SectionPos.of(X, 16, Z);
            manager.addPlayer(pos, probe);
            System.out.println("[Horizon flight] warmup");
            return;
        }
        long now = System.nanoTime();
        if (started == 0) {
            if (!ready(cache, 0)) return;
            previous = started = now;
            System.out.println("[Horizon flight] started");
            return;
        }
        maxInterval = Math.max(maxInterval, now - previous);
        previous = now;
        if (++elapsed % PERIOD == 0 && moved < DISTANCE) {
            manager.removePlayer(pos, probe);
            pos = SectionPos.of(X + ++moved, 16, Z);
            manager.addPlayer(pos, probe);
            if (!loaded(cache, moved, 0)) {
                misses++;
                System.out.println("[Horizon track] late column=" + moved);
                longest = Math.max(longest, ++streak);
            } else streak = 0;
        }
        if (moved == DISTANCE && ready(cache, DISTANCE)) {
            System.out.printf(Locale.ROOT, "[Horizon track] missing=%d longest_run=%d longest_tick_ms=%.3f elapsed_ms=%.3f period_ticks=%d%n",
                    misses, longest, maxInterval / 1e6, (now - started) / 1e6, PERIOD);
            manager.removePlayer(pos, probe);
            probe = null;
            moved++;
            System.out.println("[Horizon flight] finished");
        }
    }
}
