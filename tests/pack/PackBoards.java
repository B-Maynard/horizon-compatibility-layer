package horizon.context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Test the pack's own block entity codecs in FML without ticking a Java level. */
public final class PackBoards {
    private static final String CORE = "ftbevolutioncompanion:challenge_board";
    private static final String AUX = CORE + "_aux";
    private static int boards, links;

    public static void read(CompoundTag template) {
        var registry = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var palette = new ArrayList<BlockState>();
        for (var entry : template.getListOrEmpty("palette"))
            palette.add(NbtUtils.readBlockState(BuiltInRegistries.BLOCK, (CompoundTag) entry));
        var targets = new HashMap<BlockPos, Integer>();
        var offsets = new HashMap<BlockPos, BlockPos>();
        for (var raw : template.getListOrEmpty("blocks")) {
            var block = (CompoundTag) raw;
            if (!(block.get("nbt") instanceof CompoundTag input)) continue;
            var id = input.getStringOr("id", "");
            if (!CORE.equals(id) && !AUX.equals(id)) continue;
            var xyz = block.getListOrEmpty("pos");
            if (xyz.size() != 3) throw new IllegalStateException("Invalid board position");
            var pos = new BlockPos(xyz.getIntOr(0, 0), xyz.getIntOr(1, 0), xyz.getIntOr(2, 0));
            var state = palette.get(block.getIntOr("state", -1));
            var entity = Objects.requireNonNull(BlockEntity.loadStatic(pos, state, input.copy(), registry));
            var saved = entity.saveWithFullMetadata(registry);
            var restored = Objects.requireNonNull(BlockEntity.loadStatic(pos, state, saved.copy(), registry));
            if (!restored.saveWithFullMetadata(registry).equals(saved))
                throw new IllegalStateException("Unstable board metadata at " + pos);
            for (var key : CORE.equals(id) ? List.of("id", "width", "height", "rank") : List.of("id", "core_offset")) {
                if (input.get(key) == null || !input.get(key).equals(saved.get(key)))
                    throw new IllegalStateException("Changed " + key + " at " + pos);
            }
            if (CORE.equals(id)) {
                if (saved.getIntOr("width", 0) != 5 || saved.getIntOr("height", 0) != 5)
                    throw new IllegalStateException("Unexpected board dimensions");
                targets.put(pos, 0);
                boards++;
            } else {
                var delta = saved.getIntArray("core_offset").orElseThrow();
                offsets.put(pos, pos.offset(delta[0], delta[1], delta[2]));
                links++;
            }
        }
        for (var core : offsets.values()) {
            if (targets.computeIfPresent(core, (pos, count) -> count + 1) == null)
                throw new IllegalStateException("Missing board at " + core);
        }
        if (targets.values().stream().anyMatch(n -> n != 24))
            throw new IllegalStateException("Incomplete 5x5 board");
    }

    public static void verify() {
        System.err.println("[pack] serialized " + boards + " challenge boards and " + links + " links");
        if (boards != 10 || links != 240) throw new IllegalStateException("Unexpected pyramid board count");
    }
}
