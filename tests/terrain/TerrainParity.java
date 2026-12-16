package horizon.terrain;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.io.*;
import java.util.zip.InflaterInputStream;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StaticCache2D;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Exercise the same foreign calls as the mod, using 26.1.2's actual lerp3 as oracle. */
public final class TerrainParity {
    private static double sample(double[] c, int i, double x, double y, double z) {
        return Mth.lerp3(x, y, z, c[i], c[i+1], c[i+2], c[i+3], c[i+4], c[i+5], c[i+6], c[i+7]);
    }

    private static void check(double[] c, double[] result, Terrain.Buffers buffers) {
        int cursor = buffers.fill();
        int last = result.length;
        for (int i = 0; i < result.length; i++) {
            double x = (i / 4 % 4) / 4., z = (i % 4) / 4.;
            int h = result.length / 16;
            double y = (h - 1 - i / 16) / (double)h;
            double d = Mth.clamp(sample(c, 0, x, y, z) * c[40], -1., 1.);
            double expected = d / 2. - d * d * d / 24.;
            if (expected >= c[46]) {
                last = i;
                double gate = sample(c, 8, x, y, z);
                double a = Math.abs(sample(c, 24, x, y, z));
                double ridge = a > c[45] ? a : Math.max(a, Math.abs(sample(c, 32, x, y, z)));
                double cave = gate >= c[41] && gate < c[42] ? c[43] : sample(c, 16, x, y, z) + ridge * c[44];
                if (c[47] != 0) cave = (cave + c[48]) * c[49] + c[50];
                expected = Math.min(expected, cave);
            }
            if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(result[i]))
                throw new AssertionError(i + ": " + expected + " != " + result[i]);
        }
        if (cursor != last) throw new AssertionError("Wrong final context cursor " + cursor + " vs " + last);
    }

    private static void tails(Random random) {
        for (int count : new int[]{64, 128}) {
            var args = new double[64];
            var out = new double[count];
            var buffers = new Terrain.Buffers(args, out);
            for (int trial = 0; trial < 256; trial++) {
                for (int i = 0; i < args.length; i++) args[i] = random.nextDouble(-4, 4);
                args[11] = -1;
                args[12] = 1;
                for (int i = 16; i < 24; i++) args[i] = (i & 1) == 0 ? -6 : 6;
                for (int i = 0; i < count; i++) out[i] = random.nextDouble(-1, 1);
                var expected = out.clone();
                for (int i = 0; i < count; i++) {
                    int j = i / 16, h = count / 16, k = i % 16;
                    double layer = sample(args, 0, (k / 4) * .25, (h - j - 1.) / h, (k % 4) * .25);
                    double spline = (float)(args[16+j] + args[24+k]) < -1 ? args[13] : args[14];
                    double d = out[i] + (Math.min(args[8], layer) + Math.min(args[10], spline) * args[9]);
                    expected[i] = d < args[15] ? d : Math.min(d, args[40+j] + args[48+k]);
                }
                if (buffers.applySurface() != 0 || !Arrays.equals(expected, out))
                    throw new AssertionError("tail mismatch");
                Arrays.fill(args, 16, 40, 0.);
                args[16] = Math.nextUp(1.); // rounds to a spline boundary in float
                if (buffers.applySurface() != -1) throw new AssertionError("accepted spline interior");
            }
        }
    }

    private static void templates() {
        var blocks = new ArrayList<StructureTemplate.StructureBlockInfo>();
        for (int x = -32; x < 32; x++) for (int z = -32; z < 32; z++)
            blocks.add(new StructureTemplate.StructureBlockInfo(new BlockPos(x, z & 3, z), null, null));
        var origin = new BlockPos(-103, -35, 228);
        var box = new BoundingBox(-108, -34, 228, -93, -33, 243);
        var settings = new StructurePlaceSettings().setRotationPivot(new BlockPos(3, 4, -2));
        if (TemplateBounds.clip(blocks, origin, settings) != null)
            throw new AssertionError("unbounded placement");
        for (var rotation : Rotation.values()) for (var mirror : Mirror.values()) {
            settings.setRotation(rotation).setMirror(mirror).setBoundingBox(box);
            var expected = blocks.stream().filter(block -> box.isInside(
                    StructureTemplate.calculateRelativePosition(settings, block.pos()).offset(origin))).toList();
            var result = TemplateBounds.clip(blocks, origin, settings);
            if (expected.isEmpty() || !expected.equals(result))
                throw new AssertionError("bounds: " + rotation + "/" + mirror);
        }
    }

    private static void noise() {
        var rng = new Random(420042);
        for (int octave : new int[]{-14, -4, 0, 3}) {
            var sampler = NormalNoise.create(RandomSource.create(octave), octave, 1., 0., 0.125, -1.);
            var plan = NormalPlan.bind(sampler);
            if (plan == null) throw new AssertionError("Missing native sampler");
            for (int i = 0; i < 10000; i++) {
                double x = i < 128 ? Math.scalb(i - 64., 24) : rng.nextDouble() * 6e7 - 3e7;
                double y = i % 3 == 0 ? -0. : rng.nextDouble() * 384 - 64;
                double z = i % 3 == 0 ? 0. : rng.nextDouble() * 6e7 - 3e7;
                double actual = plan.sample(sampler, x, y, z);
                if (!Terrain.enabled || Double.doubleToRawLongBits(actual)
                        != Double.doubleToRawLongBits(sampler.getValue(x, y, z)))
                    throw new AssertionError("normal noise parity at octave " + octave + ", sample " + i);
            }
        }
        if (NormalPlan.checks.sum() == 0) throw new AssertionError("No noise comparisons");
    }

    // Region streams must still be readable by the ordinary zlib reader.
    private static void deflate() throws IOException {
        var rng = new Random(420042);
        for (int size : new int[] {0, 1, 512, 8192, 131071}) {
            byte[] raw = new byte[size];
            rng.nextBytes(raw);
            var bytes = new ByteArrayOutputStream();
            try (var stream = new FastDeflate(bytes)) {
                stream.write(raw, 0, size / 2);
                stream.flush();
                stream.write(raw, size / 2, size - size / 2);
            }
            try (var in = new InflaterInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                if (!Arrays.equals(raw, in.readAllBytes())) throw new AssertionError("region stream mismatch");
            }
        }
    }

    private static void memo() {
        var first = NormalNoise.create(RandomSource.create(42), -3, 1, 2, 3);
        var second = NormalNoise.create(RandomSource.create(43), -3, 1, 2, 3);
        for (int i = 0; i < 20000; i++) {
            var noise = (i & 2) == 0 ? first : second;
            double x = (i % 31) - 15, y = (i & 1) == 0 ? -0. : 0., z = i % 7;
            double value = NoiseMemo.sample(noise, x, y, z);
            if (Double.doubleToRawLongBits(value) != Double.doubleToRawLongBits(noise.getValue(x, y, z)))
                throw new AssertionError("wrong sampler or coordinates");
        }
        if (NoiseMemo.hits.sum() == 0) throw new AssertionError("no sampler reuse");
    }

    private static void lattice() {
        var first = new SliceMemo();
        var second = new SliceMemo();
        var column = new SliceMemo.Column(-16, 48, new double[]{1., -0.}, 127, 320, 0, 48);
        if (!first.shouldCheck() || !second.shouldCheck()) throw new AssertionError("missing initial check");
        for (int i = 1; i <= 64; i++)
            if (first.shouldCheck() != (i % 32 == 0)) throw new AssertionError("lattice sampling interval");
        first.put(column);
        if (second.get(-16, 48) != null || first.get(-16, 48) != column
                || first.get(0, 48) != null || first.get(-16, -48) != null)
            throw new AssertionError("lattice escaped its owner or coordinates");
        for (int x = -5000; x < 5000; x++)
            first.put(new SliceMemo.Column(x, 64, new double[]{x}, 1, 0, 0, 0));
        for (int x = -5000; x < 5000; x++) {
            var cached = first.get(x, 64);
            if (cached != null && cached.samples()[0] != x) throw new AssertionError("colliding lattice slots");
        }
        if (first.matches(List.of(new Object()), 0, 8, 49)) throw new AssertionError("accepted unknown sampler");
    }

    private static void headings() {
        var heading = new FlightPath.Heading();
        if (heading.update(0, 0, 0, 10) || heading.update(0, 0, 1, 10))
            throw new AssertionError("hint without horizontal movement");
        for (int i = 1; i <= 12; i++) {
            int x = -(i + 1) / 2, z = i / 2;
            if (!heading.update(x, z, i * 6, 10)) throw new AssertionError("missed crossing");
            if (i >= 4 && (heading.aheadX >= x - 2 || heading.aheadZ <= z + 2))
                throw new AssertionError("alternating boundaries lost diagonal heading");
        }
        if (!heading.update(-5, 6, 78, 10) || heading.aheadX != 2 || heading.aheadZ != 6)
            throw new AssertionError("stale heading on reversal");
        if (heading.update(20, 20, 84, 10) || heading.update(21, 20, 105, 10)
                || heading.update(22, 20, 105, 10) || heading.update(23, 20, 106, 4))
            throw new AssertionError("hint after teleport, idle, same tick or short view");
        if (!heading.update(23, 19, 112, 5) || heading.aheadX != 23 || heading.aheadZ != 16)
            throw new AssertionError("view limit or history reset");
    }

    private static void arrivals() {
        var pacer = new ArrivalPacer();
        var order = new StringBuilder();
        Runnable unexpected = () -> { throw new AssertionError("unexpected deferral"); };
        if (pacer.hold(unexpected)) throw new AssertionError("paced outside arrival");
        pacer.start(2);
        for (char c : "abcd".toCharArray())
            if (!pacer.hold(() -> order.append(c))) throw new AssertionError("missed slot");
        if (pacer.hold(unexpected) || !order.isEmpty()) throw new AssertionError("batch limit");
        pacer.advance();
        if (!order.toString().equals("abcd")) throw new AssertionError("lost release");
        if (!pacer.hold(() -> order.append('e'))) throw new AssertionError("stopped early");
        pacer.flush();
        if (!order.toString().equals("abcde")) throw new AssertionError("late cancellation");
        pacer.advance();
        if (pacer.hold(unexpected) || !order.toString().equals("abcde"))
            throw new AssertionError("paced past expiration or released twice");
    }

    private static void featureFence() {
        var fence = new FeatureFence<Object>();
        var cache = StaticCache2D.create(0, 0, 3, (x, z) -> new Object());
        var other = StaticCache2D.create(0, 0, 1, (x, z) -> new Object());
        var near = new CompletableFuture<Void>();
        var corner = new CompletableFuture<Void>();
        var far = new CompletableFuture<Void>();
        fence.track(cache.get(-1, 0), near);
        fence.track(cache.get(2, -2), corner);
        fence.track(cache.get(3, 0), far);
        if (!fence.beforeLight(other, 0, 0).isDone()) throw new AssertionError("cross-world dependency");
        var ready = fence.beforeLight(cache, 0, 0);
        var later = new CompletableFuture<Void>();
        fence.track(cache.get(1, 0), later);
        near.complete(null);
        if (ready.isDone()) throw new AssertionError("missed diagonal writer");
        corner.cancel(false);
        if (!ready.isDone() || ready.isCompletedExceptionally()) throw new AssertionError("stuck light");
        var edge = fence.beforeLight(cache, 3, 1);
        far.complete(null);
        if (edge.isDone()) throw new AssertionError("missed later writer");
        later.completeExceptionally(new IllegalStateException("test"));
        if (!edge.isDone() || edge.isCompletedExceptionally() || !later.isCompletedExceptionally()
                || !fence.beforeLight(cache, 0, 0).isDone()) throw new AssertionError("failure handling");
    }

    private static void decoration() {
        var ready = new ArrayDeque<Runnable>();
        var order = new StringBuilder();
        var queue = new DecorationQueue(ready::add, 3);
        long[] none = {};
        long[] structure = { 43L, 500L };
        queue.schedule(-2, -2, 1, structure, () -> order.append('a'));
        queue.schedule(0, 0, 1, none, () -> order.append('b')); // diagonal collision
        queue.schedule(2, 0, 1, none, () -> order.append('c')); // blocked by pending b
        queue.schedule(30, 40, 1, new long[]{500L}, () -> order.append('d')); // distant structure
        queue.schedule(-2, -5, 0, none, () -> order.append('e')); // independent light
        queue.schedule(-2, -4, 0, none, () -> order.append('f')); // adjacent light can reach a
        if (ready.size() != 2) throw new AssertionError("unsafe or serialized decoration");
        ready.removeLast().run();
        if (ready.size() != 1 || !order.toString().equals("e")) throw new AssertionError("light conflict");
        ready.remove().run();
        if (ready.size() != 3) throw new AssertionError("conflict not released");
        while (!ready.isEmpty()) ready.remove().run();
        if (!order.toString().equals("eabdfc")) throw new AssertionError(order);

        queue.schedule(0, 0, 1, none, () -> { throw new IllegalStateException("test"); });
        queue.schedule(0, 0, 1, none, () -> order.append('g'));
        try {
            ready.remove().run();
            throw new AssertionError("failure swallowed");
        } catch (IllegalStateException expected) {
            ready.remove().run();
        }
        queue.schedule(-30, -40, 1, structure, () -> {});
        queue.schedule(30, 40, 1, new long[]{501L}, () -> {});
        if (ready.size() != 2) throw new AssertionError("independent structures serialized");
        while (!ready.isEmpty()) ready.remove().run();

        var saturated = new DecorationQueue(ready::add, 1);
        var sequence = new StringBuilder();
        saturated.schedule(0, 0, 1, none, () -> sequence.append("a"));
        saturated.schedule(8, 0, 1, none, () -> sequence.append("b"));
        saturated.schedule(8, 0, 0, none, () -> sequence.append("c"));
        saturated.schedule(16, 0, 0, none, () -> sequence.append("d"));
        if (ready.size() != 2) throw new AssertionError("missing reserved light slot");
        ready.removeLast().run();
        if (!sequence.toString().equals("d") || ready.size() != 1)
            throw new AssertionError("bypassed an earlier writer");
        while (!ready.isEmpty()) ready.remove().run();
        if (!sequence.toString().equals("dabc")) throw new AssertionError(sequence);

        var closing = new DecorationQueue(task -> {
            throw new java.util.concurrent.RejectedExecutionException();
        }, 1);
        closing.schedule(0, 0, 0, none, () -> order.append('h'));
        if (!order.toString().endsWith("gh")) throw new AssertionError("lost task");
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && args[0].equals("disabled")) {
            if (Terrain.enabled) throw new AssertionError("Unexpectedly enabled native terrain");
            return;
        }
        if (!Terrain.enabled) throw new AssertionError("No library");
        noise();
        if (args.length == 1 && args[0].equals("plans")) {
            lattice();
            decoration();
            featureFence();
            headings();
            arrivals();
            templates();
            memo();
            deflate();
            if (!Terrain.enabled) throw new AssertionError("verification failed");
            System.out.println("Decoration scheduling, structure bounds and sampler isolation passed");
            return;
        }
        var rand = new Random(420042);
        tails(rand);
        double[] c = new double[51];
        for (int n : new int[] {64, 128}) {
            double[] out = new double[n];
            var buffers = new Terrain.Buffers(c, out);
            for (int trial = 0; trial < 2048; trial++) {
                for (int i = 0; i < c.length; i++) c[i] = rand.nextDouble() * 4 - 2;
                c[41] = -1;
                c[42] = 0;
                c[47] = trial % 2;
                if (trial % 7 == 0) Arrays.fill(c, 8, 16, trial % 3 == 0 ? -1. : 0.);
                if (trial % 13 == 0) Arrays.fill(c, 0, 40, -0.);
                check(c, out, buffers);
            }
        }
        try {
            new Terrain.Buffers(c, c);
            throw new AssertionError("Accepted overlapping cell arrays");
        } catch (IllegalArgumentException expected) {}
        if (new Terrain.Buffers(c, new double[63]).fill() != -1
                || new Terrain.Buffers(new double[50], new double[64]).fill() != -1)
            throw new AssertionError("Accepted an incompatible ABI");
        c[2] = Double.NaN;
        if (new Terrain.Buffers(c, new double[128]).fill() != -1) throw new AssertionError("Nonfinite corner");
        c[2] = Double.MAX_VALUE;
        if (new Terrain.Buffers(c, new double[64]).fill() != -1) throw new AssertionError("Extreme corner");
        System.out.println("393216 density values and 4096 cursor checks passed");
    }
}
