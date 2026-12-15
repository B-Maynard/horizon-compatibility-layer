package demo;

import bridge.Bindings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.startup.Entrypoint;

/** Test-only FML registration census. No world, network, players or gameplay callbacks. */
public final class BreakListener extends Entrypoint implements Bindings.Hooks {
    private StartupResult session;
    private ClassLoader previous;
    private java.lang.reflect.Method stopHost;

    @Override
    public void start() throws Exception {
        if (!"inventory".equals(System.getenv("HORIZON_PACK_TEST")))
            throw new IllegalStateException("Use scripts/test-pack --embedded");
        var thread = Thread.currentThread();
        previous = thread.getContextClassLoader();
        thread.setContextClassLoader(getClass().getClassLoader());
        try {
            var pins = new Properties();
            try (var in = getClass().getResourceAsStream("horizon-neo.properties")) {
                pins.load(in);
            }
            session = startup(new String[]{
                    "--fml.neoForgeVersion", pins.getProperty("neoforge"),
                    "--fml.mcVersion", pins.getProperty("minecraft"),
                    "--fml.neoFormVersion", pins.getProperty("neoform")
            }, true, Dist.DEDICATED_SERVER, true);
            var game = session.loader().getCurrentClassLoader();
            game.loadClass("net.minecraft.SharedConstants").getMethod("tryDetectVersion").invoke(null);
            game.loadClass("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null);
            var mods = game.loadClass("net.neoforged.neoforge.server.loading.ServerModLoader");
            mods.getMethod("load", boolean.class).invoke(null, false);
            if ((boolean) mods.getMethod("hasErrors").invoke(null))
                throw new IllegalStateException("NeoForge reported mod loading errors");
            try (var out = Files.newBufferedWriter(Path.of("mods.tsv"))) {
                for (var mod : ModList.get().getMods())
                    out.write(mod.getModId() + "\t" + mod.getVersion() + "\n");
            }
            var registry = game.loadClass("net.minecraft.core.Registry");
            var key = registry.getMethod("getKey", Object.class);
            var registryId = registry.getMethod("getId", Object.class);
            var builtin = game.loadClass("net.minecraft.core.registries.BuiltInRegistries");
            try (var out = Files.newBufferedWriter(Path.of("registry.tsv"))) {
                for (var type : new String[]{"ITEM", "BLOCK", "FLUID", "BLOCK_ENTITY_TYPE", "ENTITY_TYPE",
                        "MENU", "RECIPE_SERIALIZER", "DATA_COMPONENT_TYPE"}) {
                    var entries = (Iterable<?>) builtin.getField(type).get(null);
                    for (var entry : entries) {
                        if ("BLOCK".equals(type) && "ftb:blaze_block".equals(key.invoke(entries, entry).toString()))
                            checkBlock(game, entry);
                        out.write(type + "\t" + registryId.invoke(entries, entry) + "\t" + key.invoke(entries, entry)
                                + "\t" + entry.getClass().getName() + "\n");
                    }
                }
            }
            var blocks = game.loadClass("net.minecraft.world.level.block.Block");
            var states = (Iterable<?>) blocks.getField("BLOCK_STATE_REGISTRY").get(null);
            var getId = blocks.getMethod("getId", game.loadClass("net.minecraft.world.level.block.state.BlockState"));
            try (var out = Files.newBufferedWriter(Path.of("states.tsv"))) {
                int count = 0, max = -1;
                for (var state : states) {
                    int id = (int) getId.invoke(null, state);
                    out.write(id + "\t" + state + "\n");
                    count++;
                    max = Math.max(max, id);
                }
                System.err.println("[pack] block states=" + count + " max=" + max);
            }
            resolveSpawn(game, builtin.getField("BLOCK").get(null), getId);
            new StateMap(game, blocks,
                    game.loadClass("net.minecraft.world.level.block.state.BlockState"));
            if ("1".equals(System.getenv("HORIZON_PACK_HOST"))) {
                var adapter = game.loadClass("horizon.context.ServerCalls");
                stopHost = adapter.getMethod("stop");
                adapter.getMethod("start").invoke(null);
                System.err.println("[pack] server lifecycle ready");
                game.loadClass("horizon.context.PackMixin").getMethod("verify").invoke(null);
                var seed = System.getenv("HORIZON_PACK_STRUCTURE_SEED");
                if (seed != null)
                    game.loadClass("horizon.context.PackStructure").getMethod("plan", long.class)
                            .invoke(null, Long.parseLong(seed));
                if ("1".equals(System.getenv("HORIZON_PACK_PLAYER"))) {
                    var id = java.util.UUID.fromString("e07dc330-cb9f-34d0-b06c-7bb7282b33c4");
                    adapter.getMethod("login", java.util.UUID.class, String.class, String.class,
                            int.class, double.class, double.class, double.class)
                            .invoke(null, id, "Owner", "minecraft:overworld", 0, 0.5, 266.0, 47.5);
                    try {
                        if ("1".equals(System.getenv("HORIZON_PACK_TICK")))
                            game.loadClass("horizon.context.PackPlayer").getMethod("post", java.util.UUID.class)
                                    .invoke(null, id);
                    } finally {
                        adapter.getMethod("logout", java.util.UUID.class).invoke(null, id);
                    }
                    System.err.println("[pack] player lifecycle complete");
                }
            }
        } catch (Exception | Error e) {
            try { stop(); } catch (Exception suppressed) { e.addSuppressed(suppressed); }
            throw e;
        }
    }

    // Use the modded game codec to resolve properties that have changed since
    // these structures were authored. Never assume missing properties are inert.
    private static void resolveSpawn(ClassLoader game, Object blocks, java.lang.reflect.Method getId) throws Exception {
        var nbt = game.loadClass("net.minecraft.nbt.CompoundTag");
        var limits = game.loadClass("net.minecraft.nbt.NbtAccounter");
        var read = game.loadClass("net.minecraft.nbt.NbtIo").getMethod("readCompressed", Path.class, limits);
        var decode = game.loadClass("net.minecraft.nbt.NbtUtils").getMethod("readBlockState",
                game.loadClass("net.minecraft.core.HolderGetter"), nbt);
        var boards = "1".equals(System.getenv("HORIZON_PACK_HOST"))
                ? game.loadClass("horizon.context.PackBoards") : null;
        try (var out = Files.newBufferedWriter(Path.of("spawn.tsv"))) {
            for (var part : new String[]{"body", "foundation", "spire", "terrace"}) {
                var file = Path.of("datapacks/ftb/data/ftb/structure/spawn_pyramid", part + ".nbt");
                var root = read.invoke(null, file, limits.getMethod("create", long.class).invoke(null, 512L << 20));
                if (boards != null) boards.getMethod("read", nbt).invoke(null, root);
                var palette = (Iterable<?>) nbt.getMethod("getListOrEmpty", String.class).invoke(root, "palette");
                int index = 0;
                for (var tag : palette) {
                    var state = decode.invoke(null, blocks, tag);
                    out.write(part + "\t" + index++ + "\t" + getId.invoke(null, state) + "\t" + state + "\n");
                }
                if (System.getenv("HORIZON_PACK_STRUCTURE_SEED") != null)
                    game.loadClass("horizon.context.PackStructure").getMethod("export", String.class, nbt)
                            .invoke(null, part, root);
                if (index == 0) throw new IllegalStateException("Missing palette " + part);
            }
        }
        if (boards != null) boards.getMethod("verify").invoke(null);
    }

    // Validate the exact properties consumed by the Horizon block test.
    private static void checkBlock(ClassLoader game, Object entry) throws Exception {
        var block = game.loadClass("net.minecraft.world.level.block.Block");
        var type = game.loadClass("net.minecraft.world.level.block.state.BlockState");
        var state = block.getMethod("defaultBlockState").invoke(entry);
        var level = game.loadClass("net.minecraft.world.level.EmptyBlockGetter").getField("INSTANCE").get(null);
        var pos = game.loadClass("net.minecraft.core.BlockPos");
        var speed = type.getMethod("getDestroySpeed", game.loadClass("net.minecraft.world.level.BlockGetter"), pos)
                .invoke(state, level, pos.getField("ZERO").get(null));
        var values = java.util.List.of(speed, block.getMethod("getExplosionResistance").invoke(entry),
                type.getMethod("getLightEmission").invoke(state), type.getMethod("requiresCorrectToolForDrops").invoke(state),
                type.getMethod("getSoundType").invoke(state) ==
                        game.loadClass("net.minecraft.world.level.block.SoundType").getField("STONE").get(null));
        System.err.println("[pack] ftb:blaze_block " + values + " state=" + block.getMethod("getId", type).invoke(null, state));
        if (!values.equals(java.util.List.of(2.0f, 6.0f, 10, true, true)))
            throw new IllegalStateException("Blaze block properties changed");
    }

    @Override
    public void stop() throws Exception {
        try {
            try {
                if (stopHost != null) stopHost.invoke(null);
            } finally {
                if (session != null) session.close();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    @Override
    public boolean cancelBreak(String block, int state, int x, int y, int z, Bindings.Actor actor) {
        throw new UnsupportedOperationException("No gameplay in registration test");
    }

    @Override
    public void afterBreak(String block, int state, int x, int y, int z) {
        throw new UnsupportedOperationException("No gameplay in registration test");
    }
}
