package horizon.terrain;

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
    public final ArrivalPacer pacer = new ArrivalPacer();
    public static final LongAdder paced = new LongAdder();
    private long nextArrival;
    private final WeakHashMap<ServerPlayer, Step> last = new WeakHashMap<>();

    public void moved(ServerPlayer player, int x, int z, int view, TicketStorage tickets) {
        long tick = player.level().getGameTime();
        var prev = last.get(player);
        if (prev != null && prev.x == x && prev.z == z) return;
        last.put(player, new Step(x, z, tick));
        if (view < 5) return;
        if (prev == null) {
            // Neighbor notifications during the first fluid ticks can
            // synchronously demand chunks outside the initial four player
            // tickets. Include one border chunk, but leave post-processing
            // and simulation to the normal player tracker.
            // A reconnect storm must not multiply the initial burst. Avoid
            // the work entirely when joining an already loaded area.
            if (tick < nextArrival || player.level().getChunkSource().getChunkNow(x, z) != null) return;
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
        if (tick <= prev.tick || tick - prev.tick > 20) return;
        int dx = x - prev.x, dz = z - prev.z;
        if (Math.abs(dx) > 1 || Math.abs(dz) > 1) return;
        int reach = Math.min(7, view - 2);
        if (dx != 0 && dz != 0) reach = reach * 2 / 3;
        // The send future requires BLOCK_TICKING readiness; FULL alone can
        // leave a hole on the client. One center ticket also requests its
        // 3x3 FULL dependencies. The simulation tracker stays untouched.
        var pos = new ChunkPos(x + reach * dx, z + reach * dz);
        tickets.addTicket(new Ticket(TRANSIT, ChunkLevel.byStatus(FullChunkStatus.BLOCK_TICKING)), pos);
        hints.increment();
    }
}
