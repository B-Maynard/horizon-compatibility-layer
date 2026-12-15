package bridge;

// Valid startup probe, incompatible callback descriptor.
public final class Bindings {
    public static int ping() { return 42; }

    public static boolean cancelBreak(int block) { return false; }
}
