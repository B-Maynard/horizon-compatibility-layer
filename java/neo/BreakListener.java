package demo;

import bridge.Bindings;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.Properties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.startup.Entrypoint;
import net.neoforged.fml.ModList;

/** Run FML's server bootstrap only through mod loading. Horizon owns the tick loop. */
public final class BreakListener extends Entrypoint implements Bindings.Hooks {
    private StartupResult session;
    private ClassLoader previous;
    private IEventBus bus;
    private Constructor<?> position, event;
    private StateMap states;
    private Method contextBreak, contextStop, login, logout, command, exchange;

    @Override
    public void start() throws Exception {
        Thread thread = Thread.currentThread();
        previous = thread.getContextClassLoader();
        thread.setContextClassLoader(getClass().getClassLoader());
        try {
            var pins = new Properties();
            try (var in = getClass().getResourceAsStream("horizon-neo.properties")) {
                pins.load(in);
            }
            session = startup(new String[]{
                "--fml.neoForgeVersion", pins.getProperty("neoforge"), "--fml.mcVersion", pins.getProperty("minecraft"),
                "--fml.neoFormVersion", pins.getProperty("neoform")
            }, true, Dist.DEDICATED_SERVER, true);
            // Game types exist only in FML's transforming loader. Resolve once at startup.
            var game = session.loader().getCurrentClassLoader();
            boolean context;
            try {
                context = EventChecks.verify(session.loader().getLoadingModList(), game);
            } catch (Exception e) {
                // Let FML finish reading the JARs before closing the session on rejection.
                var scanner = session.loader().backgroundScanHandler;
                if (scanner != null) scanner.waitForScanToComplete(() -> {});
                throw e;
            }
            game.loadClass("net.minecraft.SharedConstants").getMethod("tryDetectVersion").invoke(null);
            game.loadClass("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null);
            var mods = game.loadClass("net.neoforged.neoforge.server.loading.ServerModLoader");
            mods.getMethod("load", boolean.class).invoke(null, false);
            if ((boolean) mods.getMethod("hasErrors").invoke(null)) {
                throw new IllegalStateException("NeoForge reported mod loading errors");
            }
            for (var mod : ModList.get().getMods()) {
                System.err.println("[neo-loader] loaded " + mod.getModId() + " " + mod.getVersion());
            }
            bus = (IEventBus) game.loadClass("net.neoforged.neoforge.common.NeoForge")
                    .getField("EVENT_BUS").get(null);
            var pos = game.loadClass("net.minecraft.core.BlockPos");
            var block = game.loadClass("net.minecraft.world.level.block.Block");
            var state = game.loadClass("net.minecraft.world.level.block.state.BlockState");
            var level = game.loadClass("net.minecraft.world.level.Level");
            var player = game.loadClass("net.minecraft.world.entity.player.Player");
            position = pos.getConstructor(int.class, int.class, int.class);
            event = game.loadClass("net.neoforged.neoforge.event.level.block.BreakBlockEvent")
                    .getConstructor(level, pos, state, player);
            states = new StateMap(game, block, state);
            if (!context && "1".equals(System.getenv("HORIZON_NEOFORGE_NETWORK")))
                throw new IllegalStateException("Networking requires the FTB context profile");
            if (context) {
                var adapter = game.loadClass("horizon.context.ServerCalls");
                contextStop = adapter.getMethod("stop");
                exchange = adapter.getMethod("exchange", UUID.class, String.class, byte[].class);
                login = adapter.getMethod("login", UUID.class, String.class, String.class, int.class,
                        double.class, double.class, double.class);
                logout = adapter.getMethod("logout", UUID.class);
                command = adapter.getMethod("command", UUID.class, String.class, String.class, int.class,
                        double.class, double.class, double.class, String.class);
                contextBreak = adapter.getMethod("cancelBreak", UUID.class, String.class, String.class, int.class,
                        double.class, double.class, double.class, pos, state);
                adapter.getMethod("start").invoke(null);
            }
        } catch (Exception | Error e) {
            try { stop(); } catch (Exception suppressed) { e.addSuppressed(suppressed); }
            throw e;
        }
    }

    @Override
    public byte[] exchange(UUID id, String channel, byte[] data) throws Exception {
        return (byte[]) exchange.invoke(null, id, channel, data);
    }

    @Override
    public void login(Bindings.Actor actor) throws Exception {
        if (login != null) login.invoke(null, actor.uuid(), actor.name(), actor.dimension(),
                actor.mode(), actor.px(), actor.py(), actor.pz());
    }

    @Override
    public void logout(UUID id) throws Exception {
        if (logout != null) logout.invoke(null, id);
    }

    @Override
    public String command(Bindings.Actor actor, String line) throws Exception {
        if (command == null) return null;
        return (String) command.invoke(null, actor.uuid(), actor.name(), actor.dimension(),
                actor.mode(), actor.px(), actor.py(), actor.pz(), line);
    }

    @Override
    public boolean cancelBreak(String block, int id, int x, int y, int z, bridge.Bindings.Actor actor) throws Exception {
        Object state = states.resolve(block, id);
        if (contextBreak != null) {
            if (actor == null) throw new IllegalStateException("Missing Horizon player");
            return (boolean) contextBreak.invoke(null, actor.uuid(), actor.name(), actor.dimension(),
                    actor.mode(), actor.px(), actor.py(), actor.pz(), position.newInstance(x, y, z), state);
        }
        // Ordinary profile supports only state and position.
        var attempt = (Event) event.newInstance(null, position.newInstance(x, y, z), state, null);
        bus.post(attempt);
        return ((ICancellableEvent) attempt).isCanceled();
    }

    @Override
    public void afterBreak(String block, int id, int x, int y, int z) {
        // No NeoForge equivalent to Horizon's player_destroyed_block.
    }

    @Override
    public void stop() throws Exception {
        try {
            try {
                if (contextStop != null) contextStop.invoke(null);
            } finally {
                if (session != null) session.close();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
