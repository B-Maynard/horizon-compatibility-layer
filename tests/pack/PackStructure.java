package horizon.context;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Ask the original mod to plan the pyramid. Never call placeInChunk or advance a world. */
public final class PackStructure {
    private record State(int raw, Map<String, String> properties) {}
    private record Declaration(int defaultId, java.util.List<State> states) {}
    private static final Map<String, Declaration> blocks = new LinkedHashMap<>();
    private static final Map<String, String> types = new LinkedHashMap<>();

    private static State describe(BlockState state) {
        var values = new LinkedHashMap<String, String>();
        var properties = NbtUtils.writeBlockState(state).getCompoundOrEmpty("Properties");
        for (var key : properties.keySet()) values.put(key, properties.getStringOr(key, ""));
        return new State(Block.getId(state), values);
    }

    /** Preserve NBT types and placement data. Only canonicalize the palette through the real codec. */
    public static void export(String name, CompoundTag root) throws Exception {
        var palette = root.getListOrEmpty("palette");
        for (int i = 0; i < palette.size(); i++) {
            var original = (CompoundTag) palette.get(i);
            var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, original);
            var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            if (!id.equals(original.getStringOr("Name", "")))
                throw new IllegalStateException("Substituted block in " + name + " at " + i);
            palette.set(i, NbtUtils.writeBlockState(state));
            if (!id.startsWith("minecraft:")) {
                var block = state.getBlock();
                blocks.computeIfAbsent(id, ignored -> new Declaration(Block.getId(block.defaultBlockState()),
                        block.getStateDefinition().getPossibleStates().stream().map(PackStructure::describe).toList()));
            }
        }
        for (var entry : root.getListOrEmpty("blocks")) {
            var row = (CompoundTag) entry;
            if (!(row.get("nbt") instanceof CompoundTag tag)) continue;
            var key = ((CompoundTag) palette.get(row.getIntOr("state", -1))).getStringOr("Name", "");
            if (key.startsWith("minecraft:")) continue;
            var kind = tag.getStringOr("id", "");
            if (kind.isEmpty() || !BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(Identifier.parse(kind))
                    || !types.computeIfAbsent(key, ignored -> kind).equals(kind))
                throw new IllegalStateException("Unregistered or conflicting block entity for " + key);
        }
        NbtIo.writeCompressed(root, Path.of(name + ".nbt"));
    }

    public static void plan(long seed) throws Exception {
        Files.writeString(Path.of("pyramid-blocks.json"), new Gson().toJson(Map.of("blocks", blocks, "types", types)));
        ServerCalls.call(() -> {
            var level = ServerLifecycleHooks.getCurrentServer().overworld();
            if (level.getSeed() != seed) throw new IllegalStateException("Unexpected level seed " + level.getSeed());
            var registries = level.registryAccess();
            var id = Identifier.parse("ftb:spawn_pyramid");
            var set = registries.lookupOrThrow(Registries.STRUCTURE_SET).get(id).orElseThrow().value();
            var ref = registries.lookupOrThrow(Registries.STRUCTURE).get(id).orElseThrow();
            var structure = ref.value();
            if (set.structures().size() != 1 || set.structures().getFirst().structure().value() != structure)
                throw new IllegalStateException("Unexpected structure set " + id);
            var chunks = level.getChunkSource();
            var pos = new ChunkPos(-4, -4);
            var state = chunks.getGeneratorState();
            for (int x = -5; x <= -3; x++) {
                for (int z = -5; z <= -3; z++) {
                    if (set.placement().isStructureChunk(state, x, z) != (x == -4 && z == -4))
                        throw new IllegalStateException("Unexpected fixed chunk result at " + x + "," + z);
                }
            }
            var generator = chunks.getGenerator();
            var start = structure.generate(ref, level.dimension(), registries, generator, generator.getBiomeSource(),
                    chunks.randomState(), level.getStructureManager(), seed, pos, 0, level, structure.biomes()::contains);
            if (!start.isValid() || start.getPieces().size() != 4)
                throw new IllegalStateException("Missing pyramid pieces");
            for (var piece : start.getPieces()) {
                if (!(piece instanceof PoolElementStructurePiece pool) || pool.getRotation() != Rotation.NONE)
                    throw new IllegalStateException("Unexpected pyramid piece " + piece);
            }
            var tag = start.createTag(StructurePieceSerializationContext.fromLevel(level), pos);
            NbtIo.writeCompressed(tag, Path.of("pyramid-start.nbt"));
            System.err.println("[pack] planned four pyramid pieces using " + structure.getClass().getName());
            return null;
        });
    }
}
