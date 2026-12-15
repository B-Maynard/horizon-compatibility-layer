package demo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Objects;

/** Resolve exact vanilla state descriptions once, never use a protocol fallback for gameplay. */
final class StateMap {
    private record Entry(String key, Object state) {}
    private final ArrayList<Entry> entries = new ArrayList<>();

    StateMap(ClassLoader loader, Class<?> block, Class<?> state) throws ReflectiveOperationException, IOException {
        var candidates = new HashMap<String, Object>();
        var all = (Iterable<?>) block.getField("BLOCK_STATE_REGISTRY").get(null);
        for (Object value : all) {
            String description = value.toString();
            if (candidates.put(description, value) != null) {
                throw new IllegalStateException("Duplicate Java block state " + description);
            }
        }
        Method getBlock = state.getMethod("getBlock");
        var registry = loader.loadClass("net.minecraft.core.registries.BuiltInRegistries")
                .getField("BLOCK").get(null);
        Method getKey = loader.loadClass("net.minecraft.core.Registry").getMethod("getKey", Object.class);
        Method byId = block.getMethod("stateById", int.class);
        Method stateId = block.getMethod("getId", state);
        int mapped = 0;
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("horizon-states.txt"));
             var lines = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null;) {
                int tab = line.indexOf('\t');
                String key = line.substring(0, tab);
                Object value = candidates.get(line.substring(tab + 1));
                if (value == null) {
                    entries.add(null);
                    continue;
                }
                int id = (int) stateId.invoke(null, value);
                if (id < 0 || byId.invoke(null, id) != value ||
                        !key.equals(String.valueOf(getKey.invoke(registry, getBlock.invoke(value))))) {
                    throw new IllegalStateException("Inconsistent Java registry for " + line);
                }
                entries.add(new Entry(key, value));
                mapped++;
            }
        }
        System.err.println("[state-map] " + mapped + "/" + entries.size() + " exact Horizon states");
        if (mapped == 0) throw new IllegalStateException("Empty block state mapping");
    }

    Object resolve(String block, int id) {
        Entry entry = id >= 0 && id < entries.size() ? entries.get(id) : null;
        if (entry == null || !entry.key().equals(block)) {
            throw new IllegalArgumentException("Unmapped Horizon state " + block + " #" + id);
        }
        return entry.state();
    }
}
