package horizon.context;

import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.ArrayList;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.network.negotiation.NegotiableNetworkComponent;
import net.neoforged.neoforge.network.negotiation.NegotiationResult;
import net.neoforged.neoforge.network.negotiation.NetworkComponentNegotiator;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.network.payload.ModdedNetworkPayload;
import net.neoforged.neoforge.network.registration.NetworkPayloadSetup;
import java.util.Collections;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.handling.ServerPayloadContext;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.config.ModConfigs;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.network.payload.ConfigFilePayload;
import net.neoforged.neoforge.network.configuration.SyncRegistries;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Inspect registrations only after FML has finished setting up the network codecs. */
public final class Channels extends NetworkRegistry {
    private Channels() {}

    public static void traceRegistrations() {
        var rows = new ArrayList<String>();
        PAYLOAD_REGISTRATIONS.forEach((phase, entries) -> entries.forEach((id, entry) -> {
            rows.add(phase + " " + id + " " + entry.version() + " "
                    + entry.flow().map(Enum::name).orElse("BOTH") + " "
                    + (entry.optional() ? "optional" : "required"));
        }));
        Collections.sort(rows);
        for (var row : rows) System.err.println("[channel] " + row);
    }

    private static final boolean ENABLED = "1".equals(System.getenv("HORIZON_NEOFORGE_NETWORK"));
    private static final HashMap<UUID, ByteArrayOutputStream> outgoing = new HashMap<>();

    private static volatile byte[] snapshot;

    private static String requiredPlayChannel;

    public static void freeze(int itemId, net.minecraft.world.level.block.Block block) {
        if (!ENABLED) return;
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            if (block == null) {
                requiredPlayChannel = "auroral:sync_aurora";
                buffer.writeInt(itemId);
            } else {
                requiredPlayChannel = "chisel:mode_change";
                buffer.writeInt(-1);
                buffer.writeInt(itemId);
                buffer.writeInt(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getId(block));
                buffer.writeInt(net.minecraft.world.level.block.Block.getId(block.defaultBlockState()));
                buffer.writeInt(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY.size());
            }
            new SyncRegistries().run(payload -> {
                int start = buffer.writerIndex();
                buffer.writeInt(0);
                ClientboundCustomPayloadPacket.CONFIG_STREAM_CODEC.encode(
                        buffer, new ClientboundCustomPayloadPacket(payload));
                int size = buffer.writerIndex() - start - 4;
                if (size > 1048576 || buffer.writerIndex() > 16777216)
                    throw new IllegalStateException("Registry snapshot requires splitting");
                buffer.setInt(start, size);
            });
            byte[] data = new byte[buffer.readableBytes()];
            buffer.readBytes(data);
            snapshot = data;
            System.err.println("[network] frozen registry bytes=" + data.length);
        } finally {
            buffer.release();
        }
    }

    // Only this method can run on a configuration thread. The registrations
    // have been frozen at startup. No live server or player is touched here.
    private static byte[] negotiate(byte[] data) {
        var input = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        var output = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var queries = ModdedNetworkQueryPayload.STREAM_CODEC.decode(input).queries();
            if (input.isReadable()) throw new IllegalArgumentException("Trailing registration data");
            var results = new EnumMap<ConnectionProtocol, NegotiationResult>(ConnectionProtocol.class);
            PAYLOAD_REGISTRATIONS.forEach((phase, registrations) -> {
                var local = registrations.values().stream().map(NegotiableNetworkComponent::new).toList();
                var remote = queries.getOrDefault(phase, Set.of()).stream().map(NegotiableNetworkComponent::new).toList();
                var result = NetworkComponentNegotiator.negotiate(local, remote);
                if (!result.success()) throw new IllegalArgumentException("Incompatible channels in " + phase);
                results.put(phase, result);
            });
            var setup = NetworkPayloadSetup.from(results);
            if (snapshot != null) {
                var channels = setup.getChannels(ConnectionProtocol.CONFIGURATION);
                for (String name : new String[]{"frozen_registry_sync_start", "frozen_registry", "frozen_registry_sync_completed"}) {
                    if (!channels.containsKey(Identifier.parse("neoforge:" + name)))
                        throw new IllegalArgumentException("Missing registry sync channel " + name);
                }
                if (!setup.getChannels(ConnectionProtocol.PLAY).containsKey(Identifier.parse(requiredPlayChannel)))
                    throw new IllegalArgumentException("Missing channel " + requiredPlayChannel);
            }
            ModdedNetworkPayload.STREAM_CODEC.encode(output, new ModdedNetworkPayload(setup));
            byte[] reply = new byte[output.readableBytes()];
            output.readBytes(reply);
            System.err.println("[network] negotiated play=" + setup.getChannels(ConnectionProtocol.PLAY).size());
            return reply;
        } finally {
            input.release();
            output.release();
        }
    }

    static byte[] exchange(UUID player, String channel, byte[] data, java.util.function.Function<UUID, ServerPlayer> players) {
        if (!ENABLED) throw new IllegalStateException("Networking disabled");
        if ("neoforge:register".equals(channel)) return negotiate(data);
        if ("horizon:registry_sync".equals(channel)) return snapshot;
        if (channel == null) {
            var queue = outgoing.remove(player);
            return queue == null ? null : queue.toByteArray();
        }
        inbound(players.apply(player), channel, data);
        return null;
    }

    private static final String CHANGE = "ftbchunks:request_chunk_change_packet";

    // Pinned Chunks 26.1.2.11 writes an operation ordinal, set length, two
    // signed ints per chunk, admin flag and an optional team. Accept only
    // CLAIM / UNCLAIM for a single chunk and the player's own team.
    private static boolean reviewed(String channel, byte[] data) {
        return switch (channel) {
            case "ftbteams:open_gui" -> data.length == 0;
            case CHANGE -> data.length == 12 && (data[0] == 0 || data[0] == 1)
                    && data[1] == 1 && data[10] == 0 && data[11] == 0;
            default -> false;
        };
    }

    @SuppressWarnings("unchecked")
    private static void inbound(ServerPlayer player, String channel, byte[] data) {
        if (!reviewed(channel, data)) {
            System.err.println("[network] unsupported inbound " + channel + " bytes=" + data.length);
            return;
        }
        var server = player.level().getServer();
        if (!server.isSameThread()) throw new IllegalStateException("Off-thread player packet");
        var key = Identifier.parse(channel);
        var codec = getCodec(key, ConnectionProtocol.PLAY, PacketFlow.SERVERBOUND);
        var handler = (IPayloadHandler<CustomPacketPayload>) SERVERBOUND_HANDLERS.get(ConnectionProtocol.PLAY).get(key);
        if (codec == null || handler == null) throw new IllegalArgumentException("Missing registration " + key);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(data), server.registryAccess(), ConnectionType.NEOFORGE);
        try {
            var payload = codec.decode(buffer);
            if (buffer.isReadable() || !payload.type().id().equals(key))
                throw new IllegalArgumentException("Malformed packet " + key);
            handler.handle(payload, new ServerPayloadContext(player.connection, key));
            if (CHANGE.equals(channel)) server.saveAllChunks(true, true, false);
            System.err.println("[network] handled " + channel);
        } finally {
            buffer.release();
        }
    }

    // Use NeoForge's play-phase config reload channel before the FTB login
    // messages. Only SERVER configs are eligible, as in ConfigSync.syncAllConfigs.
    public static void syncConfigs(ServerPlayer player) {
        if (!ENABLED) return;
        for (var config : ModConfigs.getConfigSet(ModConfig.Type.SERVER)) {
            if (!"neoforge-server.toml".equals(config.getFileName())
                    && !(snapshot != null && "auroral-server.toml".equals(config.getFileName())))
                throw new IllegalStateException("Unexpected server config " + config.getFileName());
            try {
                byte[] contents = java.nio.file.Files.readAllBytes(config.getFullPath());
                player.connection.send(new ClientboundCustomPayloadPacket(
                        new ConfigFilePayload(config.getFileName(), contents)));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    static boolean supports(Identifier channel) {
        if (!ENABLED || !Set.of("ftbchunks", "ftbteams", "ftblibrary").contains(channel.getNamespace()))
            return false;
        var registered = PAYLOAD_REGISTRATIONS.get(ConnectionProtocol.PLAY).get(channel);
        return registered != null && !registered.optional()
                && (registered.flow().orElse(PacketFlow.CLIENTBOUND) == PacketFlow.CLIENTBOUND
                    || CHANGE.equals(channel.toString()) || "ftbteams:open_gui".equals(channel.toString()));
    }

    public static void close(UUID player) {
        outgoing.remove(player);
    }

    public static void outbound(MinecraftServer server, UUID player, Packet<?> packet, boolean trace) {
        if ((!ENABLED && !trace) || !(packet instanceof ClientboundCustomPayloadPacket payload)) return;
        var id = payload.payload().type().id();
        if (!(payload.payload() instanceof ConfigFilePayload)
                && !(snapshot != null && id.toString().equals("auroral:sync_aurora"))
                && !Set.of("ftbchunks", "ftbteams", "ftblibrary").contains(id.getNamespace())) return;
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess(), ConnectionType.NEOFORGE);
        try {
            ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(buffer, payload);
            int size = buffer.readableBytes();
            if (trace) System.err.println("[payload] " + id + " bytes=" + size);
            if (ENABLED) {
                var queue = outgoing.computeIfAbsent(player, ignored -> new ByteArrayOutputStream());
                if (size > 1048576 || queue.size() + 4 + size > 4194304)
                    throw new IllegalStateException("FTB payload limit exceeded");
                queue.write(size >>> 24);
                queue.write(size >>> 16);
                queue.write(size >>> 8);
                queue.write(size);
                byte[] bytes = new byte[size];
                buffer.readBytes(bytes);
                queue.writeBytes(bytes);
            }
        } finally {
            buffer.release();
        }
    }
}
