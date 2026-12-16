package horizon.terrain;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.util.StaticCache2D;

/** Only observe work Minecraft has already requested. Never create a chunk dependency. */
final class FeatureFence<T> {
    // Light setup can change sky light in an adjacent section. A feature
    // one more chunk away can still test survival in that section.
    static final int REACH = 2;
    private final ConcurrentHashMap<T, CompletableFuture<?>> pending = new ConcurrentHashMap<>();

    void track(T holder, CompletableFuture<?> features) {
        if (features.isDone()) return;
        pending.put(holder, features);
        features.whenComplete((result, error) -> pending.remove(holder, features));
    }

    CompletableFuture<Void> beforeLight(StaticCache2D<T> cache, int x, int z) {
        // Holder identity isolates worlds and unloads. Snapshot once, before
        // taking a writer slot, so later submissions cannot starve lighting.
        ArrayList<CompletableFuture<?>> waits = null;
        for (int i = x - REACH; i <= x + REACH; i++) {
            for (int j = z - REACH; j <= z + REACH; j++) {
                if ((i == x && j == z) || !cache.contains(i, j)) continue;
                var future = pending.get(cache.get(i, j));
                if (future == null || future.isDone()) continue;
                if (waits == null) waits = new ArrayList<>();
                waits.add(future);
            }
        }
        if (waits == null) return CompletableFuture.completedFuture(null);
        // The original caller owns failure/cancellation. This is an ordering
        // constraint, not a request to propagate failure to unrelated chunks.
        return CompletableFuture.allOf(waits.toArray(CompletableFuture<?>[]::new))
                .handle((result, error) -> null);
    }
}
