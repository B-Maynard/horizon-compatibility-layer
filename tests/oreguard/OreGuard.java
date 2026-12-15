package test.oreguard;

import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;

@Mod("oreguard")
@EventBusSubscriber(modid = "oreguard")
public final class OreGuard {
    @SubscribeEvent
    public static void onBreak(BreakBlockEvent event) {
        boolean protect = event.getState().getBlock() == Blocks.DIAMOND_ORE;
        if (protect) event.setCanceled(true);
        System.out.println("[oreguard] y=" + event.getPos().getY() + " protected=" + protect);
    }
}
