package horizon.context;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.util.thread.SidedThreadGroups;

/**
 * FML mods identify server code by ThreadGroup. JNI-attached threads belong
 * to the default group. Serialize the Java view on one sided thread, with
 * Horizon's simulation thread waiting for each call. There is no Java tick.
 */
public final class ServerCalls {
    private static final java.util.concurrent.ExecutorService SERVER =
            Executors.newSingleThreadExecutor(task -> {
                var thread = new Thread(SidedThreadGroups.SERVER, task, "Server thread");
                thread.setContextClassLoader(ServerCalls.class.getClassLoader());
                thread.setDaemon(true);
                return thread;
            });

    static <T> T call(Callable<T> operation) throws Exception {
        var result = SERVER.submit(operation);
        boolean interrupted = false;
        try {
            for (;;) {
                try {
                    return result.get();
                } catch (InterruptedException e) {
                    // Never resume the Rust simulation while Java is still in the callback.
                    interrupted = true;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Exception cause) throw cause;
                    if (e.getCause() instanceof Error cause) throw cause;
                    throw e;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    public static void start() throws Exception {
        call(() -> {
            HorizonContext.start();
            return null;
        });
    }

    public static void stop() throws Exception {
        try {
            call(() -> {
                HorizonContext.stop();
                return null;
            });
        } finally {
            SERVER.close();
        }
    }

    public static void login(UUID id, String name, String dimension, int mode,
                             double x, double y, double z) throws Exception {
        call(() -> {
            HorizonContext.login(id, name, dimension, mode, x, y, z);
            return null;
        });
    }

    public static void logout(UUID id) throws Exception {
        call(() -> {
            HorizonContext.logout(id);
            return null;
        });
    }

    public static byte[] exchange(UUID id, String channel, byte[] data) throws Exception {
        // Frozen data and registration codecs have no dependence on the live world.
        if ("neoforge:register".equals(channel) || "horizon:registry_sync".equals(channel))
            return HorizonContext.exchange(id, channel, data);
        return call(() -> HorizonContext.exchange(id, channel, data));
    }

    public static String command(UUID id, String name, String dimension, int mode,
                                 double x, double y, double z, String line) throws Exception {
        return call(() -> HorizonContext.command(id, name, dimension, mode, x, y, z, line));
    }

    public static boolean cancelBreak(UUID id, String name, String dimension, int mode,
                                      double x, double y, double z, BlockPos pos, BlockState state) throws Exception {
        return call(() -> HorizonContext.cancelBreak(id, name, dimension, mode, x, y, z, pos, state));
    }

    private ServerCalls() {}
}
