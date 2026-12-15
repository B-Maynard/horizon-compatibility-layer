package horizon.terrain;

import java.util.*;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

/** Hoist the placement box test only across position-preserving, RNG-free processors. */
public final class TemplateBounds {
    static final LongAdder excluded = new LongAdder();

    public static List<StructureBlockInfo> clip(List<StructureBlockInfo> blocks, BlockPos origin,
                                               StructurePlaceSettings settings) {
        if (blocks.size() < 4096 || settings.getClass() != StructurePlaceSettings.class) return null;
        var box = settings.getBoundingBox();
        if (box == null) return null;
        for (var processor : settings.getProcessors()) {
            if (processor.getClass() != BlockIgnoreProcessor.class
                    && processor.getClass() != JigsawReplacementProcessor.class) return null;
        }

        // The transform is an affine signed permutation in XZ. Derive the
        // basis from Minecraft so rotations, mirrors and pivots stay in sync.
        var base = StructureTemplate.calculateRelativePosition(settings, BlockPos.ZERO);
        var dx = StructureTemplate.calculateRelativePosition(settings, new BlockPos(1, 0, 0)).subtract(base);
        var dz = StructureTemplate.calculateRelativePosition(settings, new BlockPos(0, 0, 1)).subtract(base);
        var start = base.offset(origin);
        List<StructureBlockInfo> region = new ArrayList<>();
        for (var block : blocks) {
            var p = block.pos();
            boolean inside = box.isInside(start.getX() + dx.getX()*p.getX() + dz.getX()*p.getZ(),
                    start.getY() + p.getY(), start.getZ() + dx.getZ()*p.getX() + dz.getZ()*p.getZ());
            if (Terrain.VERIFY && inside != box.isInside(
                    StructureTemplate.calculateRelativePosition(settings, p).offset(origin))) {
                Terrain.disable("structure bounds mismatch");
                return null;
            }
            if (inside) region.add(block);
        }
        // Empty palettes can change placeInWorld's return value.
        if (region.isEmpty() || region.size() == blocks.size()) return null;
        excluded.add(blocks.size() - region.size());
        return Terrain.VERIFY ? null : region;
    }
}
