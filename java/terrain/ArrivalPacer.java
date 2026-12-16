package horizon.terrain;

import java.util.ArrayDeque;

/** Spread a burst of already-loaded player chunks over server ticks.
 * Only delays reuse of completed dispatcher slots, never the chunk future
 * itself. Called on the server thread. */
public final class ArrivalPacer {
    public interface Owner {
        void horizon$release();
    }

    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private long ticks;

    public void start(long ticks) {
        this.ticks = ticks;
    }

    public boolean hold(Runnable release) {
        // Keep at most one vanilla batch. Don't assume that another mod
        // hasn't changed the dispatcher width.
        if (ticks == 0 || pending.size() >= 4) return false;
        pending.addLast(release);
        return true;
    }

    public void advance() {
        if (ticks > 0) ticks--;
        flush();
    }

    public void flush() {
        while (!pending.isEmpty()) pending.removeFirst().run();
    }
}
