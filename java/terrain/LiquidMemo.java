package horizon.terrain;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import net.minecraft.world.level.ChunkPos;

/** A Better Caves liquid table belongs to one region sampler and chunk.
 * It lives through noise filling, then the carver can retire it. Never
 * hold a reference across fills, or use it in structure height probes. */
public final class LiquidMemo {
    private static final ScopedValue<LiquidMemo> CURRENT = ScopedValue.newInstance();
    static final LongAdder hits = new LongAdder();
    private final ChunkPos pos;
    private Object owner, data;
    private int count;

    private LiquidMemo(ChunkPos pos) {
        this.pos = pos;
    }

    public static <T> T during(ChunkPos pos, Supplier<T> fill) {
        var memo = new LiquidMemo(pos);
        try {
            return ScopedValue.where(CURRENT, memo).call(fill::get);
        } finally {
            hits.add(memo.count);
        }
    }

    public static boolean present(ConcurrentHashMap<ChunkPos, ?> cache, ChunkPos key) {
        var memo = CURRENT.isBound() ? CURRENT.get() : null;
        return memo != null && memo.owner == cache && memo.data != null && memo.pos.equals(key);
    }

    public static Object lookup(ConcurrentHashMap<ChunkPos, ?> cache, ChunkPos key) {
        var memo = CURRENT.isBound() ? CURRENT.get() : null;
        if (memo == null || !memo.pos.equals(key)) return null;
        if (memo.owner == cache && memo.data != null) {
            if ((++memo.count & 1023) != 0 && !Terrain.VERIFY) return memo.data;
            if (memo.data != cache.get(key)) Terrain.disable("liquid table changed during fill");
            return null;
        }
        // A miss still runs the mod's own loader and publishes to its map.
        memo.owner = cache;
        memo.data = cache.get(key);
        return null;
    }
}
