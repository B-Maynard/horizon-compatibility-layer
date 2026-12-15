package horizon.context;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.ServicesKeySet;
import java.nio.file.Path;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.nio.file.Files;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.Services;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.DedicatedServerSettings;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ProfileResolver;
import net.minecraft.server.players.UserNameToIdResolver;
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelDataAndDimensions.WorldDataAndGenSettings;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Runs in FML's transforming class loader. No server spin, network bind, world generation or ticks. */
@Mod("horizoncontext")
public final class HorizonContext {
    private static final Path ROOT = Path.of(".horizon-neo");
    private static Host host;
    private static final boolean TRACE = "1".equals(System.getenv("HORIZON_JAVA_TRACE"));

    private static final class Profiles implements ProfileResolver, UserNameToIdResolver {
        @Override public void add(NameAndId entry) {}
        @Override public Optional<NameAndId> get(String name) { return fetchByName(name).map(NameAndId::new); }
        @Override public Optional<NameAndId> get(UUID id) { return fetchById(id).map(NameAndId::new); }
        @Override public Optional<GameProfile> fetchById(UUID id) {
            return host == null ? Optional.empty() : Optional.ofNullable(host.online.get(id))
                    .map(ServerPlayer::getGameProfile);
        }
        @Override public Optional<GameProfile> fetchByName(String name) {
            return host == null ? Optional.empty() : Optional.ofNullable(host.getPlayerList().getPlayer(name))
                    .map(ServerPlayer::getGameProfile);
        }
        @Override public void resolveOfflineUsers(boolean enabled) {}
        @Override public void save() {}
    }

    private static Services offline() {
        var profiles = new Profiles();
        return new Services(null, ServicesKeySet.EMPTY, null, profiles, profiles);
    }

    private static final class Host extends DedicatedServer {
        private View level;
        private final Map<UUID, ServerPlayer> online = new LinkedHashMap<>();
        Host(LevelStorageAccess storage, PackRepository packs, WorldStem stem, DedicatedServerSettings settings) {
            super(Thread.currentThread(), storage, packs, stem, Optional.empty(), settings,
                    DataFixers.getDataFixer(), offline());
            setPlayerList(new DedicatedPlayerList(this, stem.registries(), playerDataStorage) {
                @Override public ServerPlayer getPlayer(UUID id) { return online.get(id); }
                @Override public ServerPlayer getPlayer(String name) {
                    for (var p : online.values()) if (p.getScoreboardName().equalsIgnoreCase(name)) return p;
                    return null;
                }
                @Override public List<ServerPlayer> getPlayers() { return List.copyOf(online.values()); }
                @Override public int getPlayerCount() { return online.size(); }
            });
        }

        void install() throws Exception {
            ServerLifecycleHooks.handleServerAboutToStart(this);
            level = new View(this, storageSource, worldData.overworldData());
            forgeGetWorldMap().put(Level.OVERWORLD, level);
            markWorldsDirty();
            ServerLifecycleHooks.handleServerStarting(this);
            ServerLifecycleHooks.handleServerStarted(this);
        }

        @Override protected boolean initServer() {
            throw new UnsupportedOperationException("Horizon owns the server loop");
        }

        @Override public boolean saveAllChunks(boolean silent, boolean flush, boolean force) {
            // Flush mod-owned data through the normal save event. Horizon owns chunk storage.
            if (level == null) return false;
            NeoForge.EVENT_BUS.post(new LevelEvent.Save(level));
            return true;
        }
    }

    interface Columns {
        Holder<Biome> biome(BlockPos pos);
        int height(Heightmap.Types type, int x, int z);
    }

    /** Only blocks supplied for this callback are authoritative. An unmapped query must abort the attempt. */
    private static final class View extends ServerLevel {
        private Map<BlockPos, BlockState> cells;
        private Columns columns;
        private Map<ChunkPos, ChunkAccess> structures;
        View(Host server, LevelStorageAccess storage, net.minecraft.world.level.storage.ServerLevelData data) {
            super(server, Util.backgroundExecutor(), storage, data,
                    Level.OVERWORLD, server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM)
                    .getValue(LevelStem.OVERWORLD), false, 0, List.of(), false);
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            if (cells != null && getServer().isSameThread()) {
                var state = cells.get(pos);
                if (state != null) return state;
            }
            throw new UnsupportedOperationException("Unmapped Horizon block read at " + pos);
        }

        @Override public Holder<Biome> getBiome(BlockPos pos) {
            if (columns == null) return super.getBiome(pos);
            if (!getServer().isSameThread()) throw new IllegalStateException("Off-thread biome lookup");
            return columns.biome(pos);
        }

        @Override public int getHeight(Heightmap.Types type, int x, int z) {
            if (columns == null) return super.getHeight(type, x, z);
            if (!getServer().isSameThread()) throw new IllegalStateException("Off-thread height lookup");
            return columns.height(type, x, z);
        }

        @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            if (structures != null && getServer().isSameThread()
                    && (status == ChunkStatus.STRUCTURE_STARTS || status == ChunkStatus.STRUCTURE_REFERENCES)) {
                var chunk = structures.get(new ChunkPos(x, z));
                if (chunk != null && chunk.getPersistedStatus() == status) return chunk;
            }
            throw new UnsupportedOperationException("Unmapped Horizon chunk read " + x + "," + z + " at " + status);
        }

        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursion) {
            throw new UnsupportedOperationException("Unmapped Horizon block write");
        }
    }

    public static void start() throws Exception {
        var storage = LevelStorageSource.createDefault(ROOT).createAccess("level");
        try {
            var settingsPath = ROOT.resolve("server.properties");
            if (Files.notExists(settingsPath)) Files.createFile(settingsPath);
            var settings = new DedicatedServerSettings(settingsPath);
            var props = settings.getProperties();
            var packs = ServerPacksSource.createPackRepository(storage);
            var config = new WorldDataConfiguration(props.initialDataPackConfiguration, FeatureFlags.DEFAULT_FLAGS);
            var init = new WorldLoader.InitConfig(new WorldLoader.PackConfig(packs, config, false, true),
                    Commands.CommandSelection.DEDICATED, props.functionPermissions);
            WorldStem stem = Util.<WorldStem>blockUntilDone(executor -> WorldLoader.load(init, context -> {
                var dimensions = props.createDimensions(context.datapackWorldgen());
                var baked = dimensions.bake(context.datapackDimensions().lookupOrThrow(Registries.LEVEL_STEM));
                var data = new PrimaryLevelData(new LevelSettings("Horizon", GameType.SURVIVAL,
                        LevelSettings.DifficultySettings.DEFAULT, false, context.dataConfiguration()),
                        baked.specialWorldProperty(), baked.lifecycle());
                var info = new WorldDataAndGenSettings(data, new WorldGenSettings(props.worldOptions, dimensions));
                return new WorldLoader.DataLoadOutput<>(info, baked.dimensionsRegistryAccess());
            }, WorldStem::new, Util.backgroundExecutor(), executor)).get();
            host = new Host(storage, packs, stem, settings);
            host.install();
            if (TRACE) Channels.traceRegistrations();
            if (net.neoforged.fml.ModList.get().isLoaded("auroral")) {
                var items = net.minecraft.core.registries.BuiltInRegistries.ITEM;
                var key = net.minecraft.resources.Identifier.parse("auroral:aurora_ender_shard");
                var shard = items.getValue(key);
                if (!key.equals(items.getKey(shard)) || shard.getClass() != net.minecraft.world.item.Item.class
                        || shard.getDefaultInstance().getMaxStackSize() != 64)
                    throw new IllegalStateException("Unexpected item registration " + key);
                Channels.freeze(items.getId(shard), null);
                System.err.println("[context] registered " + key + " java_id=" + items.getId(shard));
            } else if (net.neoforged.fml.ModList.get().isLoaded("chisel")) {
                var key = net.minecraft.resources.Identifier.parse("chisel:futura_matrix");
                var items = net.minecraft.core.registries.BuiltInRegistries.ITEM;
                var blocks = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
                var block = blocks.getValue(key);
                var item = items.getValue(key);
                var state = block.defaultBlockState();
                if (!key.equals(blocks.getKey(block)) || !key.equals(items.getKey(item))
                        || block.asItem() != item || item.getDefaultInstance().getMaxStackSize() != 64
                        || !state.getProperties().isEmpty() || state.hasBlockEntity()
                        || state.getDestroySpeed(host.level, BlockPos.ZERO) != 5.0f
                        || block.getExplosionResistance() != 6.0f || state.getLightEmission() != 0
                        || !state.requiresCorrectToolForDrops()
                        || !block.getClass().getName().equals("io.github.chiselteam.chisel.block.ConnectedTextureBlock"))
                    throw new IllegalStateException("Unexpected Chisel registration");
                Channels.freeze(items.getId(item), block);
                System.err.println("[context] registered " + key + " java_id=" + items.getId(item)
                        + " state=" + net.minecraft.world.level.block.Block.getId(state)
                        + " hardness=" + state.getDestroySpeed(host.level, BlockPos.ZERO)
                        + " resistance=" + block.getExplosionResistance() + " light=" + state.getLightEmission()
                        + " requires_tool=" + state.requiresCorrectToolForDrops());
            }
            System.err.println("[context] ready");
        } catch (Exception | Error failure) {
            if (host == null) storage.close();
            throw failure;
        }
    }

    private static void sync(ServerPlayer player, String name, String dimension, int mode,
                             double x, double y, double z) {
        if (!host.isSameThread() || !player.getScoreboardName().equals(name) || player.hasDisconnected())
            throw new IllegalStateException("Stale Horizon player");
        if (!host.level.dimension().identifier().toString().equals(dimension))
            throw new UnsupportedOperationException("Unmapped Horizon dimension " + dimension);
        var type = GameType.byId(mode);
        if (type.getId() != mode) throw new IllegalArgumentException("Invalid game mode " + mode);
        player.setPos(x, y, z);
        if (player.gameMode.getGameModeForPlayer() != type && !player.setGameMode(type))
            throw new IllegalStateException("Failed to synchronize game mode " + mode);
    }

    public static void login(UUID id, String name, String dimension, int mode, double x, double y, double z) {
        if (host.online.containsKey(id)) throw new IllegalStateException("Duplicate login " + id);
        var profile = new GameProfile(id, name);
        var options = ClientInformation.createDefault();
        var player = new ServerPlayer(host, host.level, profile, options);
        var cookie = new CommonListenerCookie(profile, 0, options, false, ConnectionType.NEOFORGE);
        player.connection = new ServerGamePacketListenerImpl(host, new Connection(PacketFlow.SERVERBOUND),
                player, cookie) {
            @Override public boolean hasChannel(net.minecraft.resources.Identifier channel) {
                // Horizon owns the socket. This view has no Netty channel or
                // player entity-id mapping for NeoForge attachment packets.
                return Channels.supports(channel);
            }

            @Override public void send(Packet<?> packet) {
                Channels.outbound(host, id, packet, TRACE);
            }
        };
        sync(player, name, dimension, mode, x, y, z);
        host.online.put(id, player);
        host.level.players().add(player);
        try {
            Channels.syncConfigs(player);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
            System.err.println("[context] login " + id);
        } catch (RuntimeException | Error failure) {
            try { logout(id); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public static void logout(UUID id) {
        var player = host.online.remove(id);
        if (player == null) return;
        try {
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
        } finally {
            host.level.players().remove(player);
            Channels.close(id);
            player.disconnect();
            System.err.println("[context] logout " + id);
        }
    }

    public static byte[] exchange(UUID id, String channel, byte[] data) {
        return Channels.exchange(id, channel, data, HorizonContext::requirePlayer);
    }

    private static ServerPlayer requirePlayer(UUID id) {
        var player = host.online.get(id);
        if (player == null) throw new IllegalStateException("No live session for " + id);
        return player;
    }

    public static String command(UUID id, String name, String dimension, int mode,
                                 double x, double y, double z, String line) {
        switch (line) {
            case "ftbchunks claim", "ftbchunks unclaim", "ftbchunks info", "ftbteams party leave" -> {}
            default -> {
                if (!line.matches("ftbteams party (create|invite|join) [a-zA-Z0-9_]{1,16}")) return null;
            }
        }
        var player = requirePlayer(id);
        sync(player, name, dimension, mode, x, y, z);
        var messages = new java.util.StringJoiner("\n");
        var feedback = new CommandSource() {
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
            @Override public void sendSystemMessage(Component component) { messages.add(component.getString()); }
        };
        host.getCommands().performPrefixedCommand(player.createCommandSourceStack().withSource(feedback), line);
        if (!line.equals("ftbchunks info")) host.saveAllChunks(true, true, false);
        System.err.println("[context] command " + id + " " + line + " " + messages);
        return messages.toString();
    }

    public static boolean cancelBreak(UUID id, String name, String dimension, int mode,
                                      double x, double y, double z, BlockPos pos, BlockState state) {
        var player = requirePlayer(id);
        sync(player, name, dimension, mode, x, y, z);
        return withSnapshot(Map.of(pos.immutable(), state), null, Map.of(), () -> {
            var event = new BreakBlockEvent(host.level, pos, state, player);
            NeoForge.EVENT_BUS.post(event);
            System.err.println("[context] " + name + " " + id + " " + dimension
                    + " x=" + pos.getX() + " canceled=" + event.isCanceled());
            return event.isCanceled();
        });
    }

    static boolean withSnapshot(Map<BlockPos, BlockState> cells, Columns columns,
                                Map<ChunkPos, ChunkAccess> structures, java.util.function.BooleanSupplier callback) {
        var level = host.level;
        if (!host.isSameThread() || level.cells != null)
            throw new IllegalStateException("Invalid or nested Horizon snapshot");
        level.cells = cells;
        level.columns = columns;
        level.structures = structures;
        try {
            return callback.getAsBoolean();
        } finally {
            level.cells = null;
            level.columns = null;
            level.structures = null;
        }
    }

    public static void stop() {
        if (host == null) return;
        try {
            for (var id : List.copyOf(host.online.keySet())) logout(id);
            ServerLifecycleHooks.handleServerStopping(host);
        } finally {
            try {
                host.close();
            } finally {
                ServerLifecycleHooks.handleServerStopped(host);
                host = null;
            }
        }
    }
}
