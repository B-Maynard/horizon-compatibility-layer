package horizon.terrain.mixin;

import horizon.terrain.Terrain;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.phys.shapes.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(MultifaceBlock.class)
abstract class FaceMixin {
    // These canonical shapes have the same answer on every face. Avoid
    // contending for Block's shared shape cache during parallel decoration.
    @Redirect(method = "canAttachTo(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/Direction;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;isFaceFull("
                    + "Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/core/Direction;)Z"))
    private static boolean horizon$face(VoxelShape shape, Direction side) {
        if (Terrain.enabled && !Terrain.VERIFY) {
            if (shape == Shapes.block()) return true;
            if (shape == Shapes.empty()) return false;
            // Other shapes can also expose canonical faces. Keep the
            // ordinary cached fullness test for every noncanonical face.
            var face = shape.getFaceShape(side);
            if (face == Shapes.block()) return true;
            if (face == Shapes.empty()) return false;
            return Block.isShapeFullBlock(face);
        }
        return Block.isFaceFull(shape, side);
    }
}
