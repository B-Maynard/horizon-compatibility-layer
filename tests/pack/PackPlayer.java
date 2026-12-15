package horizon.context;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Exercise the real handlers on one snapshot, without running Player.tick or a Java game loop. */
public final class PackPlayer {
    private record Entry(String block, Map<String, String> properties) {}
    private record Column(int x, int z, Map<String, int[]> heights, int[] biomes) {}
    private record Cell(int[] pos, int radius, Entry[] palette, int[] cells, String biome,
                        Column[] columns, String[] biomeIds) {}

    private static final class Columns implements HorizonContext.Columns {
        private final Map<ChunkPos, Column> entries = new java.util.HashMap<>();
        private final BiomeManager sampler;

        Columns(Cell input, ServerLevel level) {
            var registry = level.registryAccess().lookupOrThrow(Registries.BIOME);
            var names = java.util.Arrays.stream(input.biomeIds)
                    .map(s -> registry.get(Identifier.parse(s)).orElseThrow()).toList();
            for (var column : input.columns) {
                if (entries.put(new ChunkPos(column.x, column.z), column) != null
                        || column.biomes.length != 1536 || column.heights.values().stream().anyMatch(h -> h.length != 256))
                    throw new IllegalArgumentException("Bad snapshot column");
            }
            sampler = new BiomeManager((x, y, z) -> {
                var column = column(x >> 2, z >> 2);
                int row = Math.clamp(y, -16, 79) + 16;
                return names.get(column.biomes[row * 16 + (z & 3) * 4 + (x & 3)]);
            }, BiomeManager.obfuscateSeed(level.getSeed()));
        }

        private Column column(int x, int z) {
            var column = entries.get(new ChunkPos(x, z));
            if (column == null) throw new UnsupportedOperationException("Unmapped column " + x + "," + z);
            return column;
        }

        public Holder<Biome> biome(BlockPos pos) {
            return sampler.getBiome(pos);
        }

        public int height(Heightmap.Types type, int x, int z) {
            var values = column(x >> 4, z >> 4).heights.get(type.name());
            if (values == null) throw new UnsupportedOperationException("Unmapped height " + type);
            return values[(z & 15) * 16 + (x & 15)];
        }
    }

    private static BlockState decode(Entry entry) {
        var tag = new CompoundTag();
        tag.putString("Name", entry.block);
        var properties = new CompoundTag();
        entry.properties.forEach(properties::putString);
        if (!properties.isEmpty()) tag.put("Properties", properties);
        var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, tag);
        if (!NbtUtils.writeBlockState(state).equals(tag))
            throw new IllegalArgumentException("No exact Java state for " + tag);
        return state;
    }

    public static void post(UUID id) throws Exception {
        ServerCalls.call(() -> {
            var server = ServerLifecycleHooks.getCurrentServer();
            var player = Objects.requireNonNull(server.getPlayerList().getPlayer(id));
            // The pack checks the pyramid biome every 200 ticks.
            player.tickCount = 200;
            System.err.println("[pack] posting player tick snapshot");
            var event = new PlayerTickEvent.Post(player);
            var path = Path.of("cell.json");
            if (Files.exists(path)) {
                var cell = new Gson().fromJson(Files.readString(path), Cell.class);
                var pos = new BlockPos(cell.pos[0], cell.pos[1], cell.pos[2]);
                if (!pos.equals(player.blockPosition())) throw new IllegalArgumentException("Snapshot position mismatch");
                int r = cell.radius;
                if (r < 0 || r > 8) throw new IllegalArgumentException("Invalid snapshot radius");
                var states = java.util.Arrays.stream(cell.palette).map(PackPlayer::decode).toList();
                var cells = new java.util.HashMap<BlockPos, BlockState>();
                int i = 0;
                for (int x = -r; x <= r; x++)
                    for (int y = -r; y <= r; y++)
                        for (int z = -r; z <= r; z++)
                            cells.put(pos.offset(x, y, z), states.get(cell.cells[i++]));
                if (i != cell.cells.length) throw new IllegalArgumentException("Extra snapshot cells");
                var biome = server.registryAccess().lookupOrThrow(Registries.BIOME)
                        .get(Identifier.parse(cell.biome)).orElseThrow();
                var level = server.overworld();
                var context = StructurePieceSerializationContext.fromLevel(level);
                var tag = NbtIo.readCompressed(Path.of("saved-start.nbt"), NbtAccounter.create(1L << 20));
                var start = Objects.requireNonNull(StructureStart.loadStaticStart(context, tag, level.getSeed()));
                var structure = server.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                        .get(Identifier.parse("ftb:spawn_pyramid")).orElseThrow().value();
                if (!start.isValid() || start.getStructure() != structure || !start.getBoundingBox().isInside(pos)
                        || !start.createTag(context, start.getChunkPos()).equals(tag))
                    throw new IllegalArgumentException("Invalid saved pyramid metadata");
                // Only supply the two early chunk statuses queried by StructureManager.
                // No chunk is registered with ServerChunkCache or used to tick terrain.
                var at = new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
                var refs = new ProtoChunk(at, UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
                refs.addReferenceForStructure(structure, start.getChunkPos().pack());
                refs.setPersistedStatus(ChunkStatus.STRUCTURE_REFERENCES);
                var starts = new ProtoChunk(start.getChunkPos(), UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
                starts.setStartForStructure(structure, start);
                starts.setPersistedStatus(ChunkStatus.STRUCTURE_STARTS);
                var columns = new Columns(cell, level);
                HorizonContext.withSnapshot(Map.copyOf(cells), columns, Map.of(at, refs, start.getChunkPos(), starts), () -> {
                    if (level.getBiome(pos).value() != biome.value())
                        throw new IllegalStateException("Snapshot biome mismatch");
                    if (level.structureManager().getStructureWithPieceAt(pos, structure) != start)
                        throw new IllegalStateException("Player outside saved structure");
                    System.err.println("[pack] found saved pyramid at player");

                    NeoForge.EVENT_BUS.post(event);
                    var effect = player.getEffect(MobEffects.SLOW_FALLING);
                    if (effect == null || effect.getAmplifier() != 4 || effect.getDuration() != 1200)
                        throw new IllegalStateException("Missing pyramid slow falling effect");
                    System.err.println("[pack] pyramid slow falling duration=1200 amplifier=4");
                    return true;
                });
            } else {
                NeoForge.EVENT_BUS.post(event);
            }
            System.err.println("[pack] returned from player tick snapshot");
            return null;
        });
    }
}
