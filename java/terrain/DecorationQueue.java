package horizon.terrain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.LongAdder;

/**
 * Nonblocking gate for synchronous feature and light-initialization calls.
 * Reserve the 3x3 feature write footprint, or the center for light setup.
 * Never overlap two tasks that may mutate shared structure pieces.
 */
final class DecorationQueue {
    private record Job(int x, int z, int radius, long[] starts, Runnable action) {
        boolean conflicts(Job other) {
            // Light handoffs may overlap each other at distinct centers,
            // but not a writer that can see the neighboring light data.
            int distance = radius == 0 && other.radius == 0 ? 0 : FeatureFence.REACH;
            if (Math.abs((long)x - other.x) <= distance && Math.abs((long)z - other.z) <= distance) return true;
            // Two nonadjacent chunks can still share a StructureStart. Its
            // origin chunk is enough to conservatively identify that case.
            for (long a : starts)
                for (long b : other.starts)
                    if (a == b) return true;
            return false;
        }
    }

    private final ArrayDeque<Job> pending = new ArrayDeque<>();
    private final ArrayList<Job> running = new ArrayList<>();
    private final Executor executor;
    private final int limit;
    final LongAdder overlaps = new LongAdder();

    DecorationQueue(Executor executor, int limit) {
        if (limit < 1) throw new IllegalArgumentException("Empty worker pool");
        this.executor = executor;
        this.limit = limit;
    }

    synchronized void schedule(int x, int z, int radius, long[] starts, Runnable action) {
        pending.add(new Job(x, z, radius, starts, action));
        drain();
    }

    private synchronized void complete(Job job) {
        running.remove(job);
        drain();
    }

    private void drain() {
        while (!pending.isEmpty() && running.size() <= limit) {
            Job next = next();
            if (next == null) return;
            pending.remove(next);
            if (!running.isEmpty()) overlaps.increment();
            running.add(next);
            Runnable work = () -> {
                try {
                    next.action.run();
                } finally {
                    complete(next);
                }
            };
            try {
                executor.execute(work);
            } catch (RejectedExecutionException rejected) {
                // The submitted CompletableFuture must still resolve on shutdown.
                work.run();
            }
        }
    }

    private Job next() {
        // Reserve the oldest waiter's area to prevent starvation. Do not
        // chain reservations along a whole row of unstarted feature jobs.
        // Keep order at light handoffs, which finalize the center chunk.
        Job oldest = pending.getFirst();
        // Light setup only initializes the center and hands it off to the
        // engine. Keep one slot available even with all decoration workers
        // busy, but never bypass an earlier overlapping writer.
        boolean lightOnly = running.size() == limit;
        outer: for (var job : pending) {
            if (lightOnly && job.radius != 0) continue;
            for (var busy : running)
                if (busy.conflicts(job)) continue outer;
            for (var earlier : pending) {
                if (earlier == job) break;
                if ((earlier == oldest || earlier.radius == 0 || job.radius == 0)
                        && earlier.conflicts(job)) continue outer;
            }
            return job;
        }
        return null;
    }
}
