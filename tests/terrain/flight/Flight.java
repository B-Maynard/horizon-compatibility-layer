package horizon.flight;

import java.util.Locale;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Test-only moving frontier. Use player loading tickets, not synchronous chunk loads. */
@Mod("horizonflighttest")
@EventBusSubscriber(modid = "horizonflighttest")
public final class Flight {
    private static final int X = 615, Z = 615, WIDTH = 21, DISTANCE = 48, WINDOW = 6;
    private static int ticks, next, ready;
    private static long start, previous;
    private static final long[] intervals = new long[12000];
    private static int count;

    private static void ticket(ServerChunkCache cache, int column, boolean add) {
        for (int i = 0; i < WIDTH; i++) {
            var pos = new ChunkPos(X + column, Z + i);
            if (add) cache.addTicketWithRadius(TicketType.PLAYER_LOADING, pos, 0);
            else cache.removeTicketWithRadius(TicketType.PLAYER_LOADING, pos, 0);
        }
    }

    private static boolean full(ServerChunkCache cache, int column) {
        for (int i = 0; i < WIDTH; i++)
            if (cache.getChunkNow(X + column, Z + i) == null) return false;
        return true;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (++ticks < 200 || ready == WIDTH + DISTANCE) return;
        var cache = event.getServer().overworld().getChunkSource();
        if (next == 0) {
            System.out.println("[Horizon flight] warmup");
            while (next < WIDTH) ticket(cache, next++, true);
            return;
        }
        if (start != 0) {
            long now = System.nanoTime();
            if (count == intervals.length) throw new IllegalStateException("Flight too long");
            intervals[count++] = now - previous;
            previous = now;
        }
        while (ready < next && full(cache, ready)) {
            ready++;
            if (ready == WIDTH) {
                start = previous = System.nanoTime();
                System.out.println("[Horizon flight] started");
            } else if (ready > WIDTH) {
                double ms = (System.nanoTime() - start) / 1e6;
                System.out.printf(Locale.ROOT, "[Horizon flight] columns=%d elapsed_ms=%.3f%n", ready - WIDTH, ms);
                ticket(cache, ready - WIDTH - 1, false);
            }
        }
        if (ready < WIDTH) return;
        if (ready == WIDTH + DISTANCE) {
            java.util.Arrays.sort(intervals, 0, count);
            System.out.printf(Locale.ROOT,
                    "[Horizon flight] ticks=%d p95_ms=%.3f p99_ms=%.3f longest_ms=%.3f%n", count,
                    intervals[(count * 95 - 1) / 100] / 1e6, intervals[(count * 99 - 1) / 100] / 1e6,
                    intervals[count - 1] / 1e6);
            System.out.println("[Horizon flight] finished");
            return;
        }
        while (next < WIDTH + DISTANCE && next < ready + WINDOW)
            ticket(cache, next++, true);
    }
}
