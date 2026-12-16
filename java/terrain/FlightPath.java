package horizon.terrain;

import java.util.ArrayDeque;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;

/** Server-thread-only hint, one history per dimension. Keep the vanilla
 * player throttle for the rest of the view, including initial joins. */
public final class FlightPath {
    // Loading only: never force entity ticking, simulation or persistent
    // tickets. Expire even if the player turns before the chunk is loaded.
    private static final TicketType TRANSIT = new TicketType(60,
            TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED);
    private static final TicketType ARRIVAL = new TicketType(300,
            TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED);
    static final LongAdder hints = new LongAdder(), arrivals = new LongAdder();

    private record Step(int x, int z, long tick) {}

    // Oblique flight usually crosses one axis at a time. Project the net
    // displacement of recent crossings, not the last boundary normal.
    static final class Heading {
        private final ArrayDeque<Step> recent = new ArrayDeque<>();
        int aheadX, aheadZ;

        boolean update(int x, int z, long tick, int view) {
            Step prev = recent.peekLast();
            if (prev != null && prev.x == x && prev.z == z) return false;
            if (prev == null || view < 5 || tick <= prev.tick || tick - prev.tick > 20
                    || Math.abs(x - prev.x) > 1 || Math.abs(z - prev.z) > 1) {
                recent.clear();
                recent.addLast(new Step(x, z, tick));
                return false;
            }
            Step origin = recent.getFirst();
            // Don't keep pointing into the old view after a reversal.
            if ((prev.x - origin.x) * (x - prev.x) < 0 || (prev.z - origin.z) * (z - prev.z) < 0) {
                recent.clear();
                recent.addLast(prev);
                origin = prev;
            }
            int dx = x - origin.x, dz = z - origin.z;
            double scale = Math.min(7, view - 2) / Math.hypot(dx, dz);
            aheadX = x + (int)Math.round(dx * scale);
            aheadZ = z + (int)Math.round(dz * scale);
            if (recent.size() == 5) recent.removeFirst();
            recent.addLast(new Step(x, z, tick));
            return true;
        }
    }

    public final ArrivalPacer pacer = new ArrivalPacer();
    public static final LongAdder paced = new LongAdder();
    private long nextArrival;
    private final WeakHashMap<ServerPlayer, Heading> last = new WeakHashMap<>();

    public void moved(ServerPlayer player, int x, int z, int view, TicketStorage tickets) {
        long tick = player.level().getGameTime();
        var heading = last.computeIfAbsent(player, ignored -> new Heading());
        boolean joining = heading.recent.isEmpty();
        boolean moving = heading.update(x, z, tick, view);
        if (view < 5) return;
        if (joining) {
            // Neighbor notifications during the first fluid ticks can
            // synchronously demand chunks outside the initial four player
            // tickets. Include one border chunk, but leave post-processing
            // and simulation to the normal player tracker.
            // A reconnect storm must not multiply the initial burst. Avoid
            // the work entirely when joining an already loaded area.
            if (tick < nextArrival) return;
            // Spawn selection or login can already have loaded just the
            // center. Probe nearby chunks without initiating a load.
            var cache = player.level().getChunkSource();
            if (cache.getChunkNow(x, z) != null && cache.getChunkNow(x - 4, z) != null
                    && cache.getChunkNow(x + 4, z) != null && cache.getChunkNow(x, z - 4) != null
                    && cache.getChunkNow(x, z + 4) != null) return;
            nextArrival = tick + ARRIVAL.timeout();
            pacer.start(ARRIVAL.timeout());
            arrivals.increment();
            int radius = Math.min(11, view + 1);
            int full = ChunkLevel.byStatus(FullChunkStatus.FULL);
            for (int i = -radius; i <= radius; i++)
                for (int j = -radius; j <= radius; j++)
                    tickets.addTicket(new Ticket(ARRIVAL, full), new ChunkPos(x + i, z + j));
            return;
        }
        if (!moving) return;
        // FULL neighbors alone aren't send-ready. Cover rounding at either
        // edge of the predicted path without forcing entity simulation.
        int level = ChunkLevel.byStatus(FullChunkStatus.BLOCK_TICKING);
        for (int i = -1; i <= 1; i++)
            for (int j = -1; j <= 1; j++)
                tickets.addTicket(new Ticket(TRANSIT, level), new ChunkPos(heading.aheadX + i, heading.aheadZ + j));
        hints.increment();
    }
}
