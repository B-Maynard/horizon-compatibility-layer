package horizon.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.neoforged.fml.ModList;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules;

/** Below the preliminary surface, three common top-level tests can be
 * decided by height alone. Never assume anything about the mod rule in
 * between, or about the blocks returned by the gradient rules. */
public final class DepthPlan extends SurfaceRules {
    public interface Height {
        int horizon$minimum();
        int horizon$y();
    }

    private static final String RULE = "net.minecraft.world.level.levelgen.SurfaceRules$";
    static final LongAdder checks = new LongAdder();
    private final Height context;
    private final SurfaceRule original, first, surface, extra, last;
    private final int cutoff, firstLimit, lastLimit;
    private int calls;

    private DepthPlan(Height context, SurfaceRule original, List<?> rules, int firstLimit, int lastLimit) {
        this.context = context;
        this.original = original;
        this.first = (SurfaceRule)rules.getFirst();
        this.surface = (SurfaceRule)rules.get(1);
        this.extra = rules.size() == 4 ? (SurfaceRule)rules.get(2) : null;
        this.last = (SurfaceRule)rules.getLast();
        this.firstLimit = firstLimit;
        this.lastLimit = lastLimit;
        this.cutoff = Math.max(firstLimit, lastLimit);
    }

    private static Object condition(Object rule) throws ReflectiveOperationException {
        return rule.getClass().getName().equals(RULE + "TestRule") ? BoundDensity.field(rule, "condition") : null;
    }

    private static final boolean MODERN_FIX = ModList.get().getModContainerById("modernfix")
            .map(mod -> mod.getModInfo().getVersion().toString().equals("5.27.27+mc26.1.2")).orElse(false);
    static final LongAdder excluded = new LongAdder();
    private static volatile Object impossible;

    // This ModernFix version emits two capture-free constants for biome
    // conditions. Recognize the false singleton only. Ordinary conditions
    // can depend on the current column or depth; never evaluate them here.
    public static List<?> prune(List<?> rules) {
        if (!Terrain.enabled || Terrain.VERIFY || !MODERN_FIX || rules.size() < 5) return rules;
        try {
            ArrayList<Object> kept = null;
            Object never = impossible;
            for (int i = 0; i < rules.size(); i++) {
                var rule = rules.get(i);
                var test = condition(rule);
                if (test != null && never == null) {
                    Class<?> type = test.getClass();
                    if (type.isHidden() && type.getName().startsWith(RULE + "BiomeConditionSource$$Lambda/")
                            && type.getDeclaredFields().length == 0) {
                        var method = type.getDeclaredMethod("test");
                        method.setAccessible(true);
                        if (Boolean.FALSE.equals(method.invoke(test))) impossible = never = test;
                    }
                }
                if (test != null && test == never) {
                    if (kept == null) kept = new ArrayList<>(rules.subList(0, i));
                } else if (kept != null) kept.add(rule);
            }
            if (kept == null) return rules;
            excluded.add(rules.size() - kept.size());
            return List.copyOf(kept);
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            return rules;
        }
    }

    private static int gradient(Object rule, Height context) throws ReflectiveOperationException {
        Object test = condition(rule);
        if (test == null || !test.getClass().getName().equals(RULE + "VerticalGradientConditionSource$1VerticalGradientCondition")
                || BoundDensity.field(test, "val$ruleContext") != context) return Integer.MAX_VALUE;
        int low = (int)BoundDensity.field(test, "val$trueAtAndBelow");
        int high = (int)BoundDensity.field(test, "val$falseAtAndAbove");
        return high > low ? high : Integer.MAX_VALUE;
    }

    public static Object bind(Object context, Object original) {
        if (!Terrain.enabled || !(context instanceof Height height) || !(original instanceof SurfaceRule rule)
                || !original.getClass().getName().equals(RULE + "SequenceRule")) return original;
        try {
            var rules = (List<?>)BoundDensity.field(original, "rules");
            if (rules.size() != 3 && rules.size() != 4) return original;
            int first = gradient(rules.getFirst(), height);
            if (first == Integer.MAX_VALUE) return original;
            Object test = condition(rules.get(1));
            if (test == null || !test.getClass().getName().equals(RULE + "Context$AbovePreliminarySurfaceCondition")
                    || BoundDensity.field(test, "this$0") != height) return original;
            int last = gradient(rules.getLast(), height);
            if (last == Integer.MAX_VALUE) return original;
            return new Bound(new DepthPlan(height, rule, rules, first, last));
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            return original;
        }
    }

    private record Bound(DepthPlan plan) implements SurfaceRule {
        public BlockState tryApply(int x, int y, int z) { return plan.tryApply(x, y, z); }
    }

    public interface Test { boolean test(); }
    private static final boolean TERRABLENDER = ModList.get().getModContainerById("terrablender")
            .map(mod -> mod.getModInfo().getVersion().toString().equals("26.1.2.0.3")).orElse(false);
    static final LongAdder dispatchChecks = new LongAdder();

    // A namespaced rule visits at most one biome-specific rule, then the
    // base rule. Skip that biome lookup only if *every* possible branch
    // must return null. A namespace added by another pack must qualify too.
    public static Object dispatch(Object context, Object original) {
        if (!Terrain.enabled || !TERRABLENDER || !(context instanceof Height height)
                || !(original instanceof SurfaceRule rule) || !original.getClass().getName().equals(
                "terrablender.worldgen.surface.NamespacedSurfaceRuleSource$NamespacedRule")) return original;
        try {
            if (BoundDensity.field(original, "context") != context) return original;
            var branches = (Map<?, ?>)BoundDensity.field(original, "rules");
            List<Object> all = new ArrayList<>(branches.values());
            all.add(BoundDensity.field(original, "baseRule"));
            int cutoff = Integer.MIN_VALUE;
            var tests = new ArrayList<Test>();
            for (Object branch : all) {
                if (!(branch instanceof Bound bound) || bound.plan.context != height) return original;
                var plan = bound.plan;
                cutoff = Math.max(cutoff, plan.cutoff);
                if (plan.extra != null && !guard(plan.extra, height, tests)) return original;
            }
            return new Dispatch(height, rule, cutoff, tests.toArray(Test[]::new));
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            return original;
        }
    }

    // The only additional accepted branch is a chain of pure vanilla
    // conditions ending in a stone-depth test. Use the actual condition,
    // including the current stone depths and any secondary noise.
    private static boolean guard(Object extra, Height height, List<Test> tests) throws ReflectiveOperationException {
        Object not = condition(extra);
        if (not == null || !not.getClass().getName().equals(RULE + "NotCondition")) return false;
        Object target = BoundDensity.field(not, "target");
        if (!target.getClass().getName().equals(RULE + "Context$AbovePreliminarySurfaceCondition")
                || BoundDensity.field(target, "this$0") != height) return false;
        var inner = BoundDensity.field(extra, "followup");
        var biome = condition(inner);
        if (biome != null && biome == impossible) return true;
        if (biome == null || !biome.getClass().getName().equals(RULE + "BiomeConditionSource$1BiomeCondition")
                || BoundDensity.field(biome, "val$ruleContext") != height) return false;
        var stone = condition(BoundDensity.field(inner, "followup"));
        if (!(stone instanceof Test test) || BoundDensity.field(stone, "val$ruleContext") != height) return false;
        tests.add(test);
        return true;
    }

    private static final class Dispatch implements SurfaceRule {
        private final Height context;
        private final SurfaceRule original;
        private final int cutoff;
        private final Test[] tests;
        private int skipped;

        Dispatch(Height context, SurfaceRule original, int cutoff, Test[] tests) {
            this.context = context;
            this.original = original;
            this.cutoff = cutoff;
            this.tests = tests;
        }

        @Override public BlockState tryApply(int x, int y, int z) {
            if (!Terrain.enabled || y < cutoff || context.horizon$y() != y || y >= context.horizon$minimum())
                return original.tryApply(x, y, z);
            for (Test test : tests) if (test.test()) return original.tryApply(x, y, z);
            if (!Terrain.VERIFY && (skipped++ & 1023) != 0) return null;
            dispatchChecks.increment();
            var actual = original.tryApply(x, y, z);
            if (actual != null) Terrain.disable("surface namespace mismatch");
            return actual;
        }
    }

    private BlockState tryApply(int x, int y, int z) {
        if (!Terrain.enabled || context.horizon$y() != y) return original.tryApply(x, y, z);
        // Test each exclusion independently. Near bedrock and at sea
        // level one gradient may be active without the other. Never
        // evaluate an active rule twice, including during verification.
        boolean check = Terrain.VERIFY || (calls++ & 1023) == 0;
        if (check) checks.increment();
        if (check || y < firstLimit) {
            var result = first.tryApply(x, y, z);
            if (result != null) {
                if (y >= firstLimit) Terrain.disable("first gradient mismatch");
                return result;
            }
        }
        boolean above = y >= context.horizon$minimum();
        if (check || above) {
            var result = surface.tryApply(x, y, z);
            if (result != null) {
                if (!above) Terrain.disable("deep surface guard mismatch");
                return result;
            }
        }
        if (extra != null) {
            var result = extra.tryApply(x, y, z);
            if (result != null) return result;
        }
        if (!check && y >= lastLimit) return null;
        var result = last.tryApply(x, y, z);
        if (result != null && y >= lastLimit) Terrain.disable("last gradient mismatch");
        return result;
    }
}
