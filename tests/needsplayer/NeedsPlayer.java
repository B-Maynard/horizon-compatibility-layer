package test.needsplayer;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;

@Mod("needsplayer")
@EventBusSubscriber(modid = "needsplayer")
public final class NeedsPlayer {
    @SubscribeEvent
    public static void onBreak(BreakBlockEvent event) {
        event.setCanceled(event.getPlayer().isCreative());
    }
}
