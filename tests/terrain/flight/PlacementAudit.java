package horizon.flight;

import horizon.terrain.LiquidMemo;
import horizon.terrain.PlacementWalk;
import horizon.terrain.BoundDensity;
import horizon.terrain.PlanarNoise;
import horizon.terrain.StatePlan;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import horizon.terrain.VeinPlacement;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import horizon.terrain.BlendedPlan;
import horizon.terrain.Terrain;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.IdMapper;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.placement.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/** Exercise the actual transformed classes. Consume RNG in the terminal
 * action too: an eager or reordered traversal would change later attempts. */
@EventBusSubscriber(modid = "horizonflighttest")
public final class PlacementAudit {
    private static void blended() {
        var rng = new Random(420042);
        for (var config : new double[][]{{.25, .1, 80, 160, 8}, {1, 1, 80, 160, 8},
                                        {.5, .25, 32, 60, 1}, {.001, .001, 1, 1, .1}}) {
            var noise = new BlendedNoise(RandomSource.create(rng.nextLong()), config[0], config[1],
                                         config[2], config[3], config[4]);
            var plan = BlendedPlan.bind(noise);
            if (plan == noise) throw new AssertionError("Missing blended sampler");
            for (int i = 0; i < 8192; i++) {
                var point = new DensityFunction.SinglePointContext(
                        i < 512 ? i - 256 : rng.nextInt(-30000000, 30000000),
                        i % 7 == 0 ? 0 : rng.nextInt(-2048, 2048),
                        i < 512 ? 256 - i : rng.nextInt(-30000000, 30000000));
                double result = plan.compute(point);
                if (!Terrain.enabled || Double.doubleToRawLongBits(result)
                        != Double.doubleToRawLongBits(noise.compute(point)))
                    throw new AssertionError("blended noise parity at " + point);
            }
        }
        System.out.println("[Horizon flight] 32768 blended noise samples matched Java");
    }

    private static void planar() {
        class Point implements DensityFunction.FunctionContext, BoundDensity.Cell {
            int x, y, z;
            public int blockX() { return x; }
            public int blockY() { return y; }
            public int blockZ() { return z; }
            public int horizon$index() { return 0; }
            public boolean horizon$filling() { return false; }
            public void horizon$finish(int last, int n) { throw new AssertionError("unexpected cursor write"); }
        }
        var ctx = new Point();
        var params = Holder.direct(new NormalNoise.NoiseParameters(-5, 1., .125));
        var noise = NormalNoise.create(RandomSource.create(42), params.value());
        var visitor = new DensityFunction.Visitor() {
            public DensityFunction apply(DensityFunction node) { return node; }
            public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder node) {
                return new DensityFunction.NoiseHolder(params, noise);
            }
        };
        for (double scale : new double[]{0., -0., 1.e-20, 1.}) {
            var source = DensityFunctions.noise(params, .35, scale).mapAll(visitor);
            var plan = PlanarNoise.bind(source, ctx);
            if (plan == source || (plan instanceof PlanarNoise) != (scale == 0.))
                throw new AssertionError("wrong noise binding");
            for (int i = 0; i < 4096; i++) {
                ctx.x = i / 512 - 4;
                ctx.z = i / 256 - 8;
                ctx.y = (i & 255) - 64;
                if (Double.doubleToRawLongBits(plan.compute(ctx)) != Double.doubleToRawLongBits(source.compute(ctx)))
                    throw new AssertionError("noise binding mismatch at " + i);
            }
        }
    }

    private static void palettes() {
        var ids = new IdMapper<Object>();
        for (int i = 0; i < 512; i++) ids.add(new Object());
        var strategy = Strategy.createForBlockStates(ids);
        for (int count : new int[]{1, 2, 16, 17, 64, 256, 257}) {
            var states = new PalettedContainer<>(ids.byId(0), strategy);
            var order = new LinkedHashSet<Object>();
            // Start with a non-default ID, revisit prior IDs and leave
            // an unused entry in the palette after overwriting a block.
            states.set(0, 0, 0, ids.byId(511));
            for (int i = 0; i < 4096; i++) {
                var state = ids.byId(count - 1 - i % count);
                order.add(state);
                states.set(i & 15, i >> 8, i >> 4 & 15, state);
            }
            var packed = states.pack(strategy);
            if (!packed.paletteEntries().equals(List.copyOf(order)))
                throw new AssertionError("Palette order changed at " + count);
            var decoded = PalettedContainer.unpack(strategy, packed).getOrThrow();
            for (int i = 0; i < 4096; i++) {
                if (decoded.get(i & 15, i >> 8, i >> 4 & 15) != ids.byId(count - 1 - i % count))
                    throw new AssertionError("Palette round trip at " + count + ", " + i);
            }
        }
    }

    private static void liquids() {
        var key = new ChunkPos(-4, 1);
        var a = new ConcurrentHashMap<ChunkPos, Object>();
        var b = new ConcurrentHashMap<ChunkPos, Object>();
        b.put(key, new Object());
        LiquidMemo.during(key, () -> {
            if (LiquidMemo.lookup(a, key) != null) throw new AssertionError("fabricated liquid table");
            a.put(key, new Object());
            if (LiquidMemo.lookup(a, key) != null || !LiquidMemo.present(a, key) || LiquidMemo.present(b, key)
                    || LiquidMemo.lookup(a, new ChunkPos(-4, 1)) != a.get(key))
                throw new AssertionError("lost published table");
            LiquidMemo.during(key, () -> {
                if (LiquidMemo.lookup(a, key) != null || LiquidMemo.lookup(b, key) != null
                        || LiquidMemo.lookup(b, key) != b.get(key)
                        || LiquidMemo.lookup(b, new ChunkPos(4, 1)) != null)
                    throw new AssertionError("sampler or coordinate leak");
                return null;
            });
            if (LiquidMemo.lookup(a, key) != a.get(key)) throw new AssertionError("lost enclosing fill");
            return null;
        });
        if (LiquidMemo.lookup(a, key) != null) throw new AssertionError("leaked table past fill");
    }

    @SubscribeEvent
    public static void check(ServerStartedEvent event) {
        planar();
        var rock = BlockPredicate.matchesBlocks(Blocks.STONE, Blocks.DEEPSLATE);
        var air = BlockPredicate.matchesBlocks(Blocks.AIR);
        var predicate = BlockPredicate.allOf(List.of(BlockPredicate.anyOf(List.of(rock, air)),
                BlockPredicate.not(air)));
        var test = StatePlan.bind(predicate).test();
        if (test == null || !test.test(Blocks.STONE.defaultBlockState())
                || !test.test(Blocks.DEEPSLATE.defaultBlockState()) || test.test(Blocks.AIR.defaultBlockState())
                || test.test(Blocks.GRANITE.defaultBlockState())) throw new AssertionError("state test mismatch");
        var above = BlockPredicate.matchesBlocks(BlockPos.ZERO.above(), Blocks.AIR);
        if (StatePlan.bind(BlockPredicate.allOf(List.of(rock, above))).test() != null)
            throw new AssertionError("nonlocal predicate accepted");
        for (int mask = 0; mask <= 64; mask++) {
            var paths = VeinPlacement.paths(mask, mask == 64);
            int index = 0;
            for (var from : Direction.values()) {
                if (mask != 64 && (mask & (1 << from.ordinal())) == 0) continue;
                for (var to : Direction.values()) {
                    if (from.getAxis() == to.getAxis() || (mask & (1 << to.ordinal())) != 0) continue;
                    var path = paths[index++];
                    if (path.from() != from || path.to() != to)
                        throw new AssertionError("vein path order changed for " + mask);
                }
            }
            if (index != paths.length) throw new AssertionError("extra vein paths for " + mask);
        }
        for (var state : Blocks.SCULK_VEIN.getStateDefinition().getPossibleStates()) {
            int mask = VeinPlacement.faces(state);
            for (var face : Direction.values())
                if (mask < 0 || ((mask & (1 << face.ordinal())) != 0) != MultifaceBlock.hasFace(state, face))
                    throw new AssertionError("vein face mismatch: " + state + " " + face);
        }
        if (VeinPlacement.faces(Blocks.VINE.defaultBlockState()) >= 0)
            throw new AssertionError("unrecognized vein accepted");
        palettes();
        liquids();
        blended();
        var level = event.getServer().overworld();
        var context = new PlacementContext(level, level.getChunkSource().getGenerator(), Optional.empty());
        List<PlacementModifier> steps = List.of(CountPlacement.of(7), InSquarePlacement.spread(),
                HeightRangePlacement.uniform(VerticalAnchor.absolute(-51), VerticalAnchor.absolute(245)),
                RarityFilter.onAverageOnceEvery(2), CountPlacement.of(3), RandomOffsetPlacement.ofTriangle(2, 4));
        if (!PlacementWalk.supported(steps)) throw new AssertionError("Missing placement hooks");
        for (int seed = 0; seed < 128; seed++) {
            var origin = new BlockPos(-65536 + seed, 0, seed * 99);
            var a = RandomSource.create(seed);
            var b = RandomSource.create(seed);
            var expected = new ArrayList<BlockPos>();
            var actual = new ArrayList<BlockPos>();
            Stream<BlockPos> stream = Stream.of(origin);
            for (var step : steps) stream = stream.flatMap(p -> step.getPositions(context, a, p));
            stream.forEach(p -> expected.add(p.above(a.nextInt(7))));
            PlacementWalk.run(steps, context, b, origin, p -> actual.add(p.above(b.nextInt(7))));
            if (!actual.equals(expected) || a.nextLong() != b.nextLong())
                throw new AssertionError("Placement traversal mismatch at seed " + seed);
        }
        System.out.println("[Horizon flight] placement parity passed");
    }
}
