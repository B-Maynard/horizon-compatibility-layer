package horizon.terrain.mixin;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Palette.class)
interface PaletteFactory {
    @Invoker("<init>")
    static Palette horizon$create(List<StructureBlockInfo> blocks) {
        throw new AssertionError();
    }
}
