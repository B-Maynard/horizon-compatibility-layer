package horizon.compat;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.common.api.storage.PlayerActor;
import com.refinedmods.refinedstorage.common.controller.ControllerBlockEntity;
import de.maxhenkel.pipez.blocks.PipeBlock;
import java.util.*;
import java.util.concurrent.Future;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.DirectionalPlaceContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

import static horizon.compat.Compat.check;
import static horizon.compat.Compat.record;

/** Connected fixtures in two ticking chunks. Place once, then use the saved networks as-is. */
final class Automation {
    private static final BlockPos DRIVE = new BlockPos(515, 280, 514);
    private static final BlockPos RS = new BlockPos(515, 280, 519);
    private static final BlockPos ITEMS = new BlockPos(526, 280, 515);
    private static final BlockPos FLUID = new BlockPos(526, 280, 519);
    private static final BlockPos POWER = new BlockPos(526, 280, 523);
    private static final String[] MOBS = {"twilightforest:deer", "animalgarden_seaotter:seaotter",
            "goblintraders:goblin_trader", "the_bumblezone:beehemoth"};
    private static final IActionSource SOURCE = IActionSource.empty();
    private final ServerLevel level;
    private final int previous;
    private final Set<String> failed = new HashSet<>();
    private Future<ICraftingPlan> calculation;
    private boolean submitted;
    private long startEnergy;

    Automation(ServerLevel level, String pass) {
        this.level = level;
        previous = switch (pass) {
            case "stock" -> 0;
            case "fast", "control" -> 1;
            case "return" -> 2;
            default -> throw new IllegalArgumentException(pass);
        };
    }

    private void run(String key, boolean verify, Runnable action) {
        if (failed.contains(key)) return;
        try {
            action.run();
            if (verify) record("scenarios", key, "ok");
        } catch (RuntimeException e) {
            failed.add(key);
            record("errors", key, e.toString());
            System.err.println("[Horizon compat] " + key + ": " + e);
        }
    }

    private void place(BlockPos pos, String name) {
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(name));
        var state = block.defaultBlockState();
        if (block instanceof PipeBlock pipe) {
            state = pipe.getStateForPlacement(new DirectionalPlaceContext(level, pos,
                    Direction.DOWN, new ItemStack(block), Direction.UP));
        }
        check(level.setBlockAndUpdate(pos, state), "cannot place " + name);
    }

    private void line(BlockPos source, String from, String pipe, String to) {
        // The seam between the two pipes is also the x=528 chunk boundary.
        place(source, from);
        place(source.east(3), to);
        place(source.east(2), pipe);
        place(source.east(), pipe);
        var pos = source.east();
        ((PipeBlock)level.getBlockState(pos).getBlock()).setExtracting(level, pos, Direction.WEST, true);
    }

    private void setupME() {
        place(DRIVE.west(), "ae2:creative_energy_cell");
        place(DRIVE, "ae2:drive");
        place(DRIVE.east(), "ae2:pattern_provider");
        place(DRIVE.east(2), "ae2:molecular_assembler");
        place(DRIVE.above(), "ae2:1k_crafting_storage");
        drive().getInternalInventory().setItemDirect(0, new ItemStack(item("ae2:item_storage_cell_1k")));
        ItemStack[] inputs = new ItemStack[9];
        Arrays.setAll(inputs, i -> new ItemStack(Items.IRON_INGOT));
        var input = CraftingInput.of(3, 3, Arrays.asList(inputs));
        var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        var result = recipe.value().assemble(input);
        check(result.is(Items.IRON_BLOCK) && result.getCount() == 1, "unexpected iron recipe");
        var pattern = PatternDetailsHelper.encodeCraftingPattern(recipe, inputs, result, false, false);
        var provider = (PatternProviderBlockEntity)level.getBlockEntity(DRIVE.east());
        provider.getLogic().getPatternInv().setItemDirect(0, pattern);
    }

    private DriveBlockEntity drive() {
        return (DriveBlockEntity)level.getBlockEntity(DRIVE);
    }

    private void me(boolean verify) {
        var node = drive().getMainNode();
        check(node.isActive(), "ME drive not active");
        var grid = node.getGrid();
        var storage = grid.getStorageService().getInventory();
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var block = AEItemKey.of(Items.IRON_BLOCK);
        long count = storage.extract(block, 64, Actionable.SIMULATE, SOURCE);
        check(count == previous + (verify ? 1 : 0), "iron blocks: " + count);
        check(storage.extract(iron, 64, Actionable.SIMULATE, SOURCE) == 0, "leftover ingots");
        if (verify) {
            check(submitted, "no crafting job");
            return;
        }
        var service = grid.getCraftingService();
        check(service.isCraftable(block), "iron block pattern missing");
        check(!service.getCpus().isEmpty(), "no crafting CPU");
        check(storage.insert(iron, 9, Actionable.MODULATE, SOURCE) == 9, "ME insert");
    }

    private void plan() {
        // Planning reads the ME grid's periodically refreshed storage cache.
        var grid = drive().getMainNode().getGrid();
        grid.getStorageService().invalidateCache();
        // AE2 resolves available patterns through the requester's grid node.
        var source = IActionSource.ofMachine(drive().getMainNode()::getNode);
        calculation = grid.getCraftingService().beginCraftingCalculation(level, () -> source, AEItemKey.of(Items.IRON_BLOCK), 1,
                CalculationStrategy.REPORT_MISSING_ITEMS);
    }

    private void submit() {
        if (calculation == null || !calculation.isDone()) return;
        ICraftingPlan plan;
        try {
            plan = calculation.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        check(!plan.simulation(), "missing ingredients: " + plan.missingItems().keySet()
                + " iron: " + plan.missingItems().get(AEItemKey.of(Items.IRON_INGOT))
                + " cached: " + drive().getMainNode().getGrid().getStorageService().getCachedInventory().get(AEItemKey.of(Items.IRON_INGOT)));
        var service = drive().getMainNode().getGrid().getCraftingService();
        var result = service.submitJob(plan, null, null, false, SOURCE);
        check(result.successful(), "submit: " + result.errorCode());
        submitted = true;
    }

    private void refinedStorage(boolean verify) {
        var controller = (ControllerBlockEntity)level.getBlockEntity(RS);
        var network = controller.getContainerProvider().getContainers().iterator().next().getNode().getNetwork();
        var storage = network.getComponent(StorageNetworkComponent.class);
        var actor = new PlayerActor("Owner");
        var resource = com.refinedmods.refinedstorage.common.support.resource.ItemResource.ofItemStack(new ItemStack(item("oritech:coal_dust")));
        long stored = storage.extract(resource, 128, Action.SIMULATE, actor);
        check(stored == 16 * (previous + (verify ? 1 : 0)), "RS coal dust: " + stored);
        if (!verify) {
            long inserted = storage.insert(resource, 21, Action.EXECUTE, actor);
            check(inserted == 21, "RS insert: " + inserted);
            check(storage.extract(resource, 5, Action.EXECUTE, actor) == 5, "RS extract");
        }
    }

    private Item item(String id) {
        var value = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
        check(value != Items.AIR, "unknown item " + id);
        return value;
    }

    private void items(boolean verify) {
        var processor = ItemResource.of(item("ae2:logic_processor"));
        var barrel = level.getCapability(Capabilities.Item.BLOCK, ITEMS, Direction.UP);
        var drawer = level.getCapability(Capabilities.Item.BLOCK, ITEMS.east(3), Direction.UP);
        try (var tx = Transaction.openRoot()) {
            check(barrel.extract(processor, 64, tx) == 0, "barrel not empty");
            int n = drawer.extract(processor, 64, tx);
            check(n == 13 * (previous + (verify ? 1 : 0)), "drawer count: " + n);
        }
        if (!verify) try (var tx = Transaction.openRoot()) {
            check(barrel.insert(processor, 13, tx) == 13, "fill barrel");
            tx.commit();
        }
    }

    private void fluids(boolean verify) {
        var water = FluidResource.of(Fluids.WATER);
        var from = level.getCapability(Capabilities.Fluid.BLOCK, FLUID, Direction.UP);
        var to = level.getCapability(Capabilities.Fluid.BLOCK, FLUID.east(3), Direction.UP);
        try (var tx = Transaction.openRoot()) {
            check(from.extract(water, 1000, tx) == 0, "source tank not empty");
            int n = to.extract(water, 4000, tx);
            check(n == 1000 * (previous + (verify ? 1 : 0)), "destination tank: " + n);
        }
        if (!verify) try (var tx = Transaction.openRoot()) {
            check(from.insert(water, 1000, tx) == 1000, "fill source tank");
            tx.commit();
        }
    }

    private void power(boolean verify) {
        var cell = level.getCapability(Capabilities.Energy.BLOCK, POWER.east(3), Direction.UP);
        long energy = cell.getAmountAsLong();
        if (verify) {
            check(energy > startEnergy, "no generation: " + startEnergy + " -> " + energy);
        } else {
            check(previous == 0 ? energy == 0 : energy > 0, "initial FE: " + energy);
            startEnergy = energy;
            var fuel = level.getCapability(Capabilities.Item.BLOCK, POWER, Direction.UP);
            try (var tx = Transaction.openRoot()) {
                check(fuel.insert(ItemResource.of(Items.COAL), 1, tx) == 1, "insert coal");
                tx.commit();
            }
        }
    }

    private void mob(int i, boolean verify) {
        String id = MOBS[i];
        var uuid = UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(id));
        if (!verify && previous == 0) {
            var entity = (Mob)type.create(level, EntitySpawnReason.COMMAND);
            entity.setUUID(uuid);
            entity.snapTo(514.5 + i * 3, 284, 525.5);
            entity.setNoAi(true);
            entity.setNoGravity(true);
            entity.setPersistenceRequired();
            entity.setCustomName(Component.literal(id));
            check(level.addFreshEntity(entity), "spawn");
        } else {
            var entity = (Mob)level.getEntity(uuid);
            check(entity != null && entity.isAlive() && entity.getType() == type && entity.isPersistenceRequired()
                    && entity.isNoAi() && entity.getCustomName().getString().equals(id), "mob state");
            if (verify) check(entity.tickCount > 0, "mob did not tick");
        }
    }

    void tick(int tick) {
        if (tick == 120 && previous == 0) {
            run("ae2:autocraft", false, this::setupME);
            run("refinedstorage:network", false, () -> {
                place(RS.east(), "refinedstorage:1k_storage_block");
                place(RS.west(), "refinedstorage:grid");
            });
            run("pipez:items", false, () -> line(ITEMS, "minecraft:barrel", "pipez:item_pipe", "functionalstorage:oak_1"));
            run("pipez:fluids", false, () -> line(FLUID, "enderio:fluid_tank", "pipez:fluid_pipe", "enderio:fluid_tank"));
            run("pipez:power", false, () -> line(POWER, "powah:furnator_basic", "pipez:energy_pipe", "powah:energy_cell_basic"));
        }
        if (tick == 160 && previous == 0) {
            run("refinedstorage:network", false, () -> place(RS, "refinedstorage:creative_controller"));
        }
        if (tick == 240 || tick == 540) {
            boolean verify = tick == 540;
            run("ae2:autocraft", verify, () -> me(verify));
            run("pipez:items", verify, () -> items(verify));
            run("pipez:fluids", verify, () -> fluids(verify));
            run("pipez:power", verify, () -> power(verify));
            for (int i = 0; i < MOBS.length; i++) {
                int index = i;
                run(MOBS[i], verify, () -> mob(index, verify));
            }
        }
        // The controller needs time to activate its connected storage after boot.
        if (tick == 440 || tick == 540) {
            run("refinedstorage:network", tick == 540, () -> refinedStorage(tick == 540));
        }
        if (tick == 280) run("ae2:autocraft", false, this::plan);
        if (tick > 280 && tick < 500 && !submitted) run("ae2:autocraft", false, this::submit);
    }
}
