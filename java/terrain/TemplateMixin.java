package horizon.terrain.mixin;

import horizon.terrain.*;
import java.util.List;
import net.minecraft.core.*;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = StructureTemplate.class, priority = 1500)
abstract class TemplateMixin {
    @Shadow @Final private List<Palette> palettes;
    @Shadow @Final private List<StructureEntityInfo> entityInfoList;
    @Shadow private Vec3i size;
    @Shadow private String author;
    @Unique private boolean horizon$bounded;

    // Never mutate a loaded template: other workers can place it concurrently.
    @Inject(method = "placeInWorld", at = @At("HEAD"), cancellable = true, require = 0)
    private void horizon$bound(ServerLevelAccessor world, BlockPos origin, BlockPos pivot,
            StructurePlaceSettings settings, RandomSource random, int flags,
            CallbackInfoReturnable<Boolean> result) {
        if (!Terrain.enabled || horizon$bounded || palettes.size() != 1
                || !(world instanceof WorldGenRegion) || !getClass().equals(StructureTemplate.class)) return;
        var region = TemplateBounds.clip(palettes.getFirst().blocks(), origin, settings);
        if (region == null) return;
        var view = new StructureTemplate();
        var copy = (TemplateMixin)(Object)view;
        copy.horizon$bounded = true;
        copy.palettes.add(PaletteFactory.horizon$create(region));
        copy.entityInfoList.addAll(entityInfoList);
        copy.size = size;
        copy.author = author;
        result.setReturnValue(view.placeInWorld(world, origin, pivot, settings, random, flags));
    }
}
