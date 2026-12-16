package horizon.compat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Disposable single-ticket experiment only. The isolated FULL request at (71,41)
 * needs exactly nine fresh feature passes per dimension. Never use this barrier
 * for normal generation: an arbitrary neighborhood may already be partly saved.
 */
public final class Replay {
    public static final ScopedValue<Boolean> BYPASS = ScopedValue.newInstance();
    private static final Map<String, List<String>> order = new HashMap<>();
    private static final Map<String, Map<String, Task>> queued = new HashMap<>();

    static {
        Path file = Path.of("replay.txt");
        if (System.getenv("HORIZON_COMPAT_PASS") != null && Files.exists(file)) {
            try {
                for (String line : Files.readAllLines(file)) {
                    var parts = List.of(line.split(" "));
                    order.put(parts.getFirst(), parts.subList(1, parts.size()));
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private record Task(Supplier<CompletableFuture<ChunkAccess>> action, CompletableFuture<ChunkAccess> ticket) {}

    public static boolean active() {
        return !order.isEmpty() && !BYPASS.isBound();
    }

    public static CompletableFuture<ChunkAccess> submit(String dimension, String pos,
                                                       Supplier<CompletableFuture<ChunkAccess>> action) {
        var task = new Task(action, new CompletableFuture<>());
        Map<String, Task> row;
        synchronized (queued) {
            row = queued.computeIfAbsent(dimension, key -> new HashMap<>());
            if (row.putIfAbsent(pos, task) != null) throw new IllegalStateException("duplicate feature " + pos);
            task.ticket.orTimeout(25, TimeUnit.SECONDS);
            if (row.size() < 9) return task.ticket;
        }
        // Never wait on a generation worker or execute callbacks holding the lock.
        // Re-enter the original ChunkStep (including Horizon, if present) once.
        CompletableFuture<?> previous = CompletableFuture.completedFuture(null);
        for (String coord : order.get(dimension)) {
            Task next = row.get(coord);
            previous = previous.thenCompose(unused -> ScopedValue.where(BYPASS, true).call(next.action::get))
                    .whenComplete((chunk, error) -> {
                        if (error == null) next.ticket.complete(chunk);
                        else next.ticket.completeExceptionally(error);
                    });
        }
        return task.ticket;
    }
}
