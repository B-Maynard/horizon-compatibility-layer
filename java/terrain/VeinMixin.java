package horizon.terrain.mixin;

import horizon.terrain.VeinChecks;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.minecraft.world.level.block.SculkVeinBlock$SculkVeinSpreaderConfig")
abstract class VeinMixin implements VeinChecks {}
