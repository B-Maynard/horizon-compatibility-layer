package demo;

/** Bridge demo only. */
public final class BreakListener implements bridge.Bindings.Hooks {
    public boolean cancelBreak(String block, int state, int x, int y, int z, bridge.Bindings.Actor actor) {
        return "minecraft:diamond_ore".equals(block);
    }

    public void afterBreak(String block, int state, int x, int y, int z) {
        if ("1".equals(System.getenv("HORIZON_JAVA_TRACE"))) {
            System.err.println("[demo] afterBreak " + block + " at " + x + "," + y + "," + z);
        }
    }
}
