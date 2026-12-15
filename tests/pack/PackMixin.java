package horizon.context;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackSource;

/** Check a real FTB Evolution Companion transformation on a Java path used by WorldLoader. */
public final class PackMixin {
    public static void verify() throws Exception {
        var path = Path.of("mods", "auroral-26.1.2-1.5.12.jar");
        var expected = new TreeMap<String, byte[]>();
        try (var jar = new ZipFile(path.toFile())) {
            for (var file : jar.stream().toList()) {
                if (file.isDirectory() || !file.getName().startsWith("data/auroral/recipe/")) continue;
                try (var stream = jar.getInputStream(file)) {
                    expected.put(file.getName().substring("data/auroral/".length()), stream.readAllBytes());
                }
            }
        }
        if (expected.isEmpty()) throw new IllegalStateException("Empty reference archive");
        var location = new PackLocationInfo("probe", Component.literal("Test"), PackSource.DEFAULT, Optional.empty());
        var pack = new FilePackResources.FileResourcesSupplier(path).openPrimary(location);
        // An ordinary vanilla listing could return identical bytes. Verify the
        // companion's injected cache is populated, reused and then released too.
        var index = FilePackResources.class.getDeclaredField("ftbevo$dataIndex");
        if (!index.trySetAccessible()) throw new IllegalStateException("Cannot observe FTB resource index");
        try (pack) {
            Object previous = null;
            for (int pass = 0; pass < 2; pass++) {
                var actual = new HashMap<String, byte[]>();
                pack.listResources(PackType.SERVER_DATA, "auroral", "recipe", (key, supplier) -> {
                    try (var stream = supplier.get()) {
                        if (actual.put(key.getPath(), stream.readAllBytes()) != null)
                            throw new IllegalStateException("Duplicate recipe " + key);
                    } catch (IOException error) {
                        throw new UncheckedIOException(error);
                    }
                });
                var current = index.get(pack);
                if (current == null || (pass > 0 && current != previous))
                    throw new IllegalStateException("Index was not reused");
                previous = current;
                if (!expected.keySet().equals(actual.keySet()))
                    throw new IllegalStateException("Indexed resource set differs");
                for (var entry : expected.entrySet()) {
                    if (!java.util.Arrays.equals(entry.getValue(), actual.get(entry.getKey())))
                        throw new IllegalStateException("Indexed bytes differ for " + entry.getKey());
                }
            }
        }
        if (index.get(pack) != null) throw new IllegalStateException("Index retained after close");
        System.err.println("[pack] FTB index matched " + expected.size() + " recipes twice and closed");
    }

    private PackMixin() {}
}
