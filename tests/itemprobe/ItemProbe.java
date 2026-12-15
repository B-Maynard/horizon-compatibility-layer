package test.itemprobe;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client-only test observer. No network registrations or changes to inventory. */
@Mod("itemprobe")
@EventBusSubscriber(modid = "itemprobe")
public final class ItemProbe {
    private static String last, lastBlock;

    @SubscribeEvent
    public static void observed(ClientTickEvent.Post event) {
        var game = Minecraft.getInstance();
        if ("1".equals(System.getenv("HORIZON_TEST_MENU")) && game.isGameLoadFinished()
                && game.getOverlay() == null && game.screen instanceof net.minecraft.client.gui.screens.TitleScreen) {
            System.out.println("[item-probe] reached title screen");
            game.stop();
            return;
        }
        var player = game.player;
        if (player == null) return;
        var pos = new net.minecraft.core.BlockPos(4, -60, 7);
        var state = player.level().getBlockState(pos);
        var valueAt = BuiltInRegistries.BLOCK.getKey(state.getBlock()) + " java_state="
                + net.minecraft.world.level.block.Block.getId(state);
        if (!valueAt.equals(lastBlock)) {
            System.out.println("[block-probe] " + valueAt);
            lastBlock = valueAt;
        }
        var stack = player.getMainHandItem();
        var items = BuiltInRegistries.ITEM;
        var value = items.getKey(stack.getItem()) + " count=" + stack.getCount()
                + " java_id=" + items.getId(stack.getItem());
        if (!value.equals(last)) {
            System.out.println("[item-probe] " + value);
            last = value;
        }
    }
}
