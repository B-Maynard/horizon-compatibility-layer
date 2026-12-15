package horizon.managed;

import com.google.gson.Gson;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Horizon's engine control protocol. NeoForge owns all simulation and player sockets. */
@Mod("horizonmanaged")
@EventBusSubscriber(modid = "horizonmanaged")
public final class HorizonManaged {
    private static final Gson JSON = new Gson();
    private static final Path ENDPOINT = Path.of(".horizon/engine.json");
    private static final Semaphore SLOTS = new Semaphore(32);
    private static final Deque<Long> ticks = new ArrayDeque<>();
    private static final Deque<Map<String, Object>> events = new ArrayDeque<>();
    private static long sequence;
    private static ServerSocket listener;

    @SubscribeEvent
    public static void started(ServerStartedEvent event) throws IOException {
        if (!"1".equals(System.getenv("HORIZON_SUPERVISED")))
            throw new IllegalStateException("Expected horizon-server");
        var server = event.getServer();
        var socket = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
        listener = socket;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        // On Windows inherit the private server directory ACL; POSIX attributes
        // are not supported by the Windows filesystem provider.
        var tmp = ENDPOINT.getFileSystem().supportedFileAttributeViews().contains("posix")
                ? Files.createTempFile(ENDPOINT.getParent(), "engine", ".tmp",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                : Files.createTempFile(ENDPOINT.getParent(), "engine", ".tmp");
        Files.writeString(tmp, JSON.toJson(Map.of("port", socket.getLocalPort(), "token", token)));
        Files.move(tmp, ENDPOINT, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        Thread.startVirtualThread(() -> {
            while (!socket.isClosed()) {
                try {
                    var client = socket.accept();
                    if (SLOTS.tryAcquire()) {
                        Thread.startVirtualThread(() -> serve(server, client, token));
                    } else {
                        client.close();
                    }
                } catch (IOException e) {
                    if (!socket.isClosed()) server.halt(false);
                    break;
                }
            }
        });
        // NeoForge's own Done line has a logger between /INFO] and ':', and precedes
        // ServerStartedEvent. Publish Horizon's readiness marker only after binding.
        System.out.println("[Horizon/INFO]: Done (NeoForge control ready)");
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) throws IOException {
        if (listener != null) {
            listener.close();
            Files.deleteIfExists(ENDPOINT);
        }
    }

    private static String line(Reader input, int limit) throws IOException {
        var value = new StringBuilder();
        for (int c; (c = input.read()) >= 0 && value.length() <= limit;) {
            if (c == '\n') return value.toString();
            if (c == '\r') break;
            value.append((char)c);
        }
        return null;
    }

    private static void serve(MinecraftServer server, Socket socket, String token) {
        try (socket;
             var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             var out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8)) {
            socket.setSoTimeout(5000);
            if (!("auth " + token).equals(line(reader, 80))) return;
            out.println("{\"ok\":true}");
            socket.setSoTimeout(60000);
            for (String request; (request = line(reader, 32768)) != null;) {
                String command = request;
                // Never access game state on a network thread.
                var result = server.submit(() -> answer(server, command));
                try {
                    out.println(result.get(29, TimeUnit.SECONDS));
                } catch (TimeoutException e) {
                    result.cancel(false);
                    return;
                } catch (ExecutionException e) {
                    out.println("{\"error\":\"NeoForge request failed\"}");
                }
                if (out.checkError()) return;
            }
        } catch (IOException ignored) {
            // Short-lived CLI connections and supervisor shutdown.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            SLOTS.release();
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long now = System.nanoTime();
        ticks.add(now);
        while (now - ticks.getFirst() > 5_000_000_000L) ticks.removeFirst();
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) { record("join", event); }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { record("leave", event); }

    private static void record(String kind, PlayerEvent event) {
        var player = event.getEntity();
        events.add(Map.of("type", kind, "seq", ++sequence, "time", System.currentTimeMillis(),
                "name", player.getGameProfile().name(), "uuid", player.getUUID().toString()));
        if (events.size() > 1000) events.removeFirst();
    }

    private static String answer(MinecraftServer server, String request) {
        if (request.equals("server-status")) return status(server);
        if (request.equals("server-mods")) {
            return JSON.toJson(Map.of("mods", ModList.get().getMods().stream().map(mod ->
                    Map.of("id", mod.getModId(), "version", mod.getVersion().toString())).toList()));
        }
        if (request.startsWith("server-events ")) {
            long since = Long.parseLong(request.substring(14));
            return JSON.toJson(Map.of("next", sequence, "events", events.stream()
                    .filter(e -> (long)e.get("seq") > since).toList()));
        }
        if (request.startsWith("console ")) {
            var output = new ArrayList<String>();
            var source = server.createCommandSourceStack().withSource(new CommandSource() {
                public void sendSystemMessage(Component message) { output.add(message.getString()); }
                public boolean acceptsSuccess() { return true; }
                public boolean acceptsFailure() { return true; }
                public boolean shouldInformAdmins() { return false; }
            });
            server.getCommands().performPrefixedCommand(source, request.substring(8));
            return JSON.toJson(Map.of("output", output));
        }
        return "{\"error\":\"unsupported NeoForge control request\"}";
    }

    private static double percentile(long[] samples, int p) {
        return samples.length == 0 ? 0 : samples[samples.length * p / 100] / 1e6;
    }

    private static String status(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers().stream().map(p -> Map.of(
                "name", p.getGameProfile().name(), "uuid", p.getUUID().toString(),
                "address", p.getIpAddress(), "ping_ms", p.connection.latency(),
                "dimension", p.level().dimension().identifier().toString(),
                "position", List.of(p.getX(), p.getY(), p.getZ()))).toList();
        var samples = Arrays.stream(server.getTickTimesNanos()).filter(n -> n > 0).sorted().toArray();
        double tps = server.isPaused() || ticks.size() < 2 ? 0
                : (ticks.size() - 1) * 1e9 / Math.max(1, ticks.getLast() - ticks.getFirst());
        return JSON.toJson(Map.of("players", players, "max_players", server.getPlayerList().getMaxPlayers(),
                "chunks", server.overworld().getChunkSource().getLoadedChunksCount(),
                "paused", server.isPaused(), "target_tps", server.tickRateManager().tickrate(), "tps", tps,
                "mspt", Map.of("average", server.getAverageTickTimeNanos() / 1e6,
                        "p50", percentile(samples, 50), "p95", percentile(samples, 95),
                        "p99", percentile(samples, 99))));
    }
}
