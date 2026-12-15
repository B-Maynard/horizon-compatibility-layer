package horizon.terrain;

import java.util.*;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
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

    private static void check(double[] c, double[] result) {
        int cursor = Terrain.fill(c, result);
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
                if (Terrain.applySurface(args, out) != 0 || !Arrays.equals(expected, out))
                    throw new AssertionError("tail mismatch");
                Arrays.fill(args, 16, 40, 0.);
                args[16] = Math.nextUp(1.); // rounds to a spline boundary in float
                if (Terrain.applySurface(args, out) != -1) throw new AssertionError("accepted spline interior");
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

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("disabled")) {
            if (Terrain.enabled) throw new AssertionError("Unexpectedly enabled native terrain");
            return;
        }
        if (!Terrain.enabled) throw new AssertionError("No library");
        if (args.length == 1 && args[0].equals("plans")) {
            templates();
            memo();
            if (!Terrain.enabled) throw new AssertionError("verification failed");
            System.out.println("Structure bounds and sampler isolation passed");
            return;
        }
        var rand = new Random(420042);
        tails(rand);
        double[] c = new double[51];
        for (int n : new int[] {64, 128}) {
            double[] out = new double[n];
            for (int trial = 0; trial < 2048; trial++) {
                for (int i = 0; i < c.length; i++) c[i] = rand.nextDouble() * 4 - 2;
                c[41] = -1;
                c[42] = 0;
                c[47] = trial % 2;
                if (trial % 7 == 0) Arrays.fill(c, 8, 16, trial % 3 == 0 ? -1. : 0.);
                if (trial % 13 == 0) Arrays.fill(c, 0, 40, -0.);
                check(c, out);
            }
        }
        if (Terrain.fill(c, new double[63]) != -1 || Terrain.fill(new double[50], new double[64]) != -1)
            throw new AssertionError("Accepted an incompatible ABI");
        c[2] = Double.NaN;
        if (Terrain.fill(c, new double[128]) != -1) throw new AssertionError("Nonfinite corner");
        c[2] = Double.MAX_VALUE;
        if (Terrain.fill(c, new double[64]) != -1) throw new AssertionError("Extreme corner");
        System.out.println("393216 density values and 4096 cursor checks passed");
    }
}
