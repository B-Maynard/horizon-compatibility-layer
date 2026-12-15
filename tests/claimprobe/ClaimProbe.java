package test.claimprobe;

import com.mojang.authlib.GameProfile;
import horizon.context.Channels;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import dev.ftb.mods.ftbchunks.api.FTBChunksAPI;
import dev.ftb.mods.ftblibrary.math.ChunkDimPos;
import dev.ftb.mods.ftbteams.data.TeamManagerImpl;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Stock-only reference. No network clients or fake-player exemptions. */
@Mod("claimprobe")
@EventBusSubscriber(modid = "claimprobe")
public final class ClaimProbe {
    /** A protocol test client reuses the pinned stock registrations. */
    private static final class Offer extends NetworkRegistry {
        static void write() {
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                var query = ModdedNetworkQueryPayload.fromRegistry(PAYLOAD_REGISTRATIONS);
                ModdedNetworkQueryPayload.STREAM_CODEC.encode(buffer, query);
                byte[] bytes = new byte[buffer.readableBytes()];
                buffer.readBytes(bytes);
                java.nio.file.Files.write(java.nio.file.Path.of("registration.bin"), bytes);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            } finally {
                buffer.release();
            }
        }
    }

    private static ServerPlayer player(MinecraftServer server, String name) {
        var id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        var profile = new GameProfile(id, name);
        var options = ClientInformation.createDefault();
        var player = new ServerPlayer(server, server.overworld(), profile, options);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var cookie = new CommonListenerCookie(profile, 0, options, false, ConnectionType.NEOFORGE);
        player.connection = new ServerGamePacketListenerImpl(server, connection, player, cookie) {
            // There is no client to receive team sync packets in this server-only test.
            @Override public void send(Packet<?> packet) { Channels.outbound(server, id, packet, true); }
        };
        TeamManagerImpl.INSTANCE.playerLoggedIn(player, id, name);
        return player;
    }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        var server = event.getServer();
        Channels.traceRegistrations();
        Offer.write();
        var level = server.overworld();
        var owner = player(server, "Owner");
        var visitor = player(server, "Visitor");
        var manager = FTBChunksAPI.api().getManager();
        var chunk = new ChunkDimPos(level.dimension(), 0, 0);
        if (manager.getChunk(chunk) == null) {
            var result = manager.getOrCreateData(owner).claim(owner.createCommandSourceStack(), chunk, false);
            if (!result.isSuccess()) throw new IllegalStateException(result.getResultId());
            System.out.println("[probe] claimed");
        }
        var team = manager.getChunk(chunk).getTeamData().getTeam();
        if (!team.getTeamId().equals(owner.getUUID())
                || manager.getChunk(new ChunkDimPos(level.dimension(), 1, 0)) != null) {
            throw new IllegalStateException("Unexpected team or boundaries");
        }
        var claimed = manager.getChunk(chunk).getPos();
        System.out.println("[probe] claim=" + team.getTeamId() + " " + claimed.dimension().identifier()
                + " " + claimed.x() + " " + claimed.z());
        for (var player : new ServerPlayer[]{owner, visitor}) {
            for (int x : new int[]{15, 16}) {
                var pos = new BlockPos(x, -60, 7);
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                var attempt = new BreakBlockEvent(level, pos, level.getBlockState(pos), player);
                NeoForge.EVENT_BUS.post(attempt);
                System.out.println("[probe] " + player.getUUID() + " x=" + x + " canceled=" + attempt.isCanceled());
            }
            TeamManagerImpl.INSTANCE.playerLoggedOut(player);
        }
        System.out.println("[probe] complete");
    }
}
