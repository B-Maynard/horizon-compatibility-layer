package horizon.compat;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IAEPowerStorage;
import com.google.gson.Gson;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Test-only observer and fixtures. Never installed by the pack installer. */
@Mod("horizoncompatprobe")
@EventBusSubscriber(modid = "horizoncompatprobe")
public final class Compat {
    private static final String PASS = System.getenv("HORIZON_COMPAT_PASS");
    private static final Map<String, Map<String, String>> report = new TreeMap<>();

    static void record(String group, Object id, String result) {
        report.computeIfAbsent(group, key -> new TreeMap<>()).put(id.toString(), result);
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static ItemStack sample(Ingredient ingredient) {
        return ingredient.items().map(h -> new ItemStack(h.value())).filter(ingredient::test)
                .findFirst().orElse(ItemStack.EMPTY);
    }

    // Use actual registered recipe instances. Don't invent NBT or special inputs.
    private static void craft(ServerLevel level, String id, NormalCraftingRecipe recipe) {
        List<ItemStack> stacks = new ArrayList<>();
        int width, height;
        if (recipe instanceof ShapedRecipe shaped) {
            width = shaped.getWidth();
            height = shaped.getHeight();
            for (var slot : shaped.getIngredients()) {
                var stack = slot.map(Compat::sample).orElse(ItemStack.EMPTY);
                if (slot.isPresent() && stack.isEmpty()) {
                    record("skipped", id, "no matching ingredient");
                    return;
                }
                stacks.add(stack);
            }
        } else {
            for (var slot : recipe.placementInfo().ingredients()) stacks.add(sample(slot));
            if (stacks.isEmpty() || stacks.stream().anyMatch(ItemStack::isEmpty)) {
                record("skipped", id, "no matching ingredient");
                return;
            }
            width = Math.min(3, stacks.size());
            height = (stacks.size() + width - 1) / width;
            while (stacks.size() < width * height) stacks.add(ItemStack.EMPTY);
        }
        var input = CraftingInput.of(width, height, stacks);
        check(recipe.matches(input, level), "recipe did not match");
        var result = recipe.assemble(input);
        check(!result.isEmpty(), "empty result");
        record("crafted", id, result.getCount() + " " + BuiltInRegistries.ITEM.getKey(result.getItem()));
    }

    private static void audit(MinecraftServer server) {
        for (var mod : ModList.get().getMods())
            record("mods", mod.getModId(), mod.getVersion().toString());
        server.registryAccess().registries().forEach(entry -> {
            for (var id : entry.value().keySet()) record("registry " + entry.key().identifier(), id, "present");
        });
        var ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess(), ConnectionType.NEOFORGE);
        try {
            for (var item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                var id = BuiltInRegistries.ITEM.getKey(item);
                try {
                    var stack = new ItemStack(item);
                    var tag = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
                    check(ItemStack.matches(stack, ItemStack.CODEC.parse(ops, tag).getOrThrow()), "NBT");
                    buf.clear();
                    ItemStack.STREAM_CODEC.encode(buf, stack);
                    check(ItemStack.matches(stack, ItemStack.STREAM_CODEC.decode(buf)) && !buf.isReadable(), "wire");
                    record("items", id, "ok");
                } catch (RuntimeException e) { record("errors", "item " + id, e.toString()); }
            }
        } finally {
            buf.release();
        }
        for (var block : BuiltInRegistries.BLOCK) {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            try {
                var state = block.defaultBlockState();
                var tag = BlockState.CODEC.encodeStart(ops, state).getOrThrow();
                check(BlockState.CODEC.parse(ops, tag).getOrThrow() == state, "block state");
                record("blocks", id, "ok");
            } catch (RuntimeException e) { record("errors", "block " + id, e.toString()); }
        }
        for (var holder : server.getRecipeManager().getRecipes()) {
            var recipe = holder.value();
            String id = holder.id().identifier().toString();
            record("recipes", id, BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString());
            if (recipe.getClass() == ShapedRecipe.class || recipe.getClass() == ShapelessRecipe.class) {
                try { craft(server.overworld(), id, (NormalCraftingRecipe)recipe); }
                catch (RuntimeException e) { record("errors", "recipe " + id, e.toString()); }
            }
        }
    }

    private static final String[] BLOCKS = {"ironfurnaces:iron_furnace", "functionalstorage:oak_1",
            "enderio:fluid_tank", "ae2:energy_cell"};
    private static final BlockPos BASE = new BlockPos(520, 300, 520);

    private static void machine(ServerLevel level, int index, int row, boolean setup) {
        var pos = BASE.offset(index * 2, 0, row);
        String id = BLOCKS[index];
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
        if (setup) level.setBlockAndUpdate(pos, block.defaultBlockState());
        check(level.getBlockState(pos).is(block) && level.getBlockEntity(pos) != null, "missing block entity");
        switch (index) {
            case 0 -> {
                var inventory = (Container)level.getBlockEntity(pos);
                if (setup) {
                    inventory.setItem(0, new ItemStack(Items.RAW_IRON));
                    inventory.setItem(1, new ItemStack(Items.COAL));
                    inventory.setChanged();
                } else {
                    var output = inventory.getItem(2);
                    check(inventory.getItem(0).isEmpty() && output.is(Items.IRON_INGOT)
                            && output.getCount() == 1, "smelting: " + output);
                }
            }
            case 1 -> {
                var logic = ItemResource.of(BuiltInRegistries.ITEM.getValue(Identifier.parse("ae2:logic_processor")));
                var drawer = level.getCapability(Capabilities.Item.BLOCK, pos, Direction.UP);
                try (var tx = Transaction.openRoot()) {
                    if (setup) {
                        check(drawer.insert(logic, 42, tx) == 42, "insert");
                        tx.commit();
                    } else check(drawer.extract(logic, 43, tx) == 42, "extract"); // rollback
                }
            }
            case 2 -> {
                var tank = level.getCapability(Capabilities.Fluid.BLOCK, pos, Direction.UP);
                var water = FluidResource.of(Fluids.WATER);
                try (var tx = Transaction.openRoot()) {
                    if (setup) {
                        check(tank.insert(water, 1000, tx) == 1000, "fill");
                        tx.commit();
                    } else check(tank.extract(water, 1001, tx) == 1000, "drain");
                }
            }
            case 3 -> {
                // AE2 cells use AE units and the AE API, not a sided FE port.
                var cell = (IAEPowerStorage)level.getBlockEntity(pos);
                if (setup) check(cell.injectAEPower(1000, Actionable.MODULATE) == 0, "charge");
                check(cell.getAECurrentPower() == 1000, "stored AE: " + cell.getAECurrentPower());
            }
        }
    }

    private static void machines(ServerLevel level, int row, boolean setup) {
        for (int i = 0; i < BLOCKS.length; i++) {
            try {
                machine(level, i, row, setup);
                record((setup ? "placed" : "verified") + row, BLOCKS[i], "ok");
            } catch (RuntimeException e) { record("errors", row + " " + BLOCKS[i], e.toString()); }
        }
    }

    private static Automation automation;
    private static int ticks;
    private static final Deque<ServerLevel> levels = new ArrayDeque<>();
    private static ChunkPos target;
    private static boolean done;

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (done || PASS == null || ++ticks < 100) return;
        var server = event.getServer();
        var level = server.overworld();
        if (ticks == 100) {
            audit(server);
            server.getAllLevels().forEach(levels::add);
            level.setChunkForced(32, 32, true);
            level.setChunkForced(33, 32, true);
            automation = new Automation(level, PASS);
            return;
        }
        automation.tick(ticks);
        if (ticks == 120) {
            machines(level, 0, PASS.equals("stock"));
            if (!PASS.equals("stock")) machines(level, 2, (PASS.equals("fast") || PASS.equals("control")));
        }
        // One fresh chunk per dimension, serially. Use a different location
        // on the accelerated run so we aren't just measuring the loader.
        if (!levels.isEmpty()) {
            var next = levels.getFirst();
            var cache = next.getChunkSource();
            if (target == null) {
                target = new ChunkPos((PASS.equals("fast") || PASS.equals("control")) ? 71 : 41, 41);
                cache.addTicketWithRadius(TicketType.PLAYER_LOADING, target, 0);
            } else if (cache.getChunkNow(target.x(), target.z()) != null) {
                record("dimensions", next.dimension().identifier(), "full");
                cache.removeTicketWithRadius(TicketType.PLAYER_LOADING, target, 0);
                levels.removeFirst();
                target = null;
            }
            return;
        }
        if (ticks < 540) return;
        machines(level, 0, false);
        if (!PASS.equals("stock")) machines(level, 2, false);
        level.setChunkForced(32, 32, false);
        level.setChunkForced(33, 32, false);
        Files.writeString(Path.of("compat.json"), new Gson().toJson(report));
        done = true;
        System.out.println("[Horizon compat] complete");
    }
}
