package demo;

public final class BreakListener implements bridge.Bindings.Hooks {
    private final Thread owner = Thread.currentThread();
    private boolean first = true;

    public boolean cancelBreak(String block, int state, int x, int y, int z, bridge.Bindings.Actor actor) {
        if (Thread.currentThread() != owner) throw new AssertionError("wrong Java thread");
        if (first) {
            first = false;
            throw new IllegalStateException("intentional first callback failure");
        }
        return false;
    }

    public void afterBreak(String block, int state, int x, int y, int z) {
        throw new IllegalStateException("intentional post-removal failure");
    }
}
