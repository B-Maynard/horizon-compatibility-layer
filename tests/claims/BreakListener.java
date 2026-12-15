package demo;

import bridge.Bindings;
import java.util.UUID;

/** One private chunk for differential tests only. No FTB classes or team emulation. */
public final class BreakListener implements Bindings.Hooks {
    private final UUID owner;
    private final String dimension;
    private final int chunkX, chunkZ;

    public BreakListener() {
        String[] fields = System.getenv("TEST_CLAIM").split(" ");
        if (fields.length != 4) throw new IllegalArgumentException("Expected owner, dimension and chunk X/Z");
        owner = UUID.fromString(fields[0]);
        dimension = fields[1];
        chunkX = Integer.parseInt(fields[2]);
        chunkZ = Integer.parseInt(fields[3]);
    }

    @Override
    public boolean cancelBreak(String block, int state, int x, int y, int z, Bindings.Actor actor) {
        if (actor == null) return true;
        boolean claimed = actor.dimension().equals(dimension)
                && Math.floorDiv(x, 16) == chunkX && Math.floorDiv(z, 16) == chunkZ;
        boolean deny = claimed && !actor.uuid().equals(owner);
        System.err.println("[claims] " + actor.name() + " " + actor.uuid() + " " + actor.dimension()
                + " x=" + x + " canceled=" + deny);
        return deny;
    }

    @Override
    public void afterBreak(String block, int state, int x, int y, int z) {}
}
