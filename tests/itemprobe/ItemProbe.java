package test.itemprobe;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client-only probe. Only the managed multiplayer test requests a normal player drop. */
@Mod("itemprobe")
@EventBusSubscriber(modid = "itemprobe")
public final class ItemProbe {
    private static String last, lastBlock;
    private static int droppedAt = -1;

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
        boolean managed = "1".equals(System.getenv("HORIZON_TEST_MANAGED"));
        var pos = managed ? new net.minecraft.core.BlockPos(0, 270, 47) : new net.minecraft.core.BlockPos(4, -60, 7);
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
        if (!managed) return;
        if (droppedAt < 0 && valueAt.startsWith("ftb:blaze_block ") && value.startsWith("ftb:blaze_block count=2 ")) {
            String[] machines = {"ae2:charger", "refinedstorage:controller", "ironfurnaces:iron_furnace",
                    "functionalstorage:oak_1"};
            for (int i = 0; i < machines.length; i++) {
                var target = pos.offset(i + 1, 0, 0);
                var block = player.level().getBlockState(target).getBlock();
                if (!machines[i].equals(BuiltInRegistries.BLOCK.getKey(block).toString())
                        || player.level().getBlockEntity(target) == null) return;
            }
            String[] expected = {"sophisticatedbackpacks:backpack", "ae2:logic_processor", "oritech:coal_dust"};
            for (int i = 0; i < expected.length; i++) {
                var slot = player.getInventory().getItem(i + 1);
                if (slot.getCount() != 1 || !expected[i].equals(items.getKey(slot.getItem()).toString())) return;
            }
            if (!player.drop(false)) throw new IllegalStateException("Client refused the item drop");
            droppedAt = player.tickCount;
            System.out.println("[item-probe] managed block and inventory synced");
        }
        // A predicted change alone isn't evidence. The harness checks the saved player slot too.
        if (droppedAt >= 0 && player.tickCount - droppedAt >= 10) game.stop();
    }
}
