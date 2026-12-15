package demo;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.util.jar.JarInputStream;
import java.util.HexFormat;
import java.util.Properties;
import java.security.MessageDigest;
import java.util.HashSet;
import net.neoforged.fml.loading.LoadingModList;

/** Check direct references to the mapped event API before subscribers can run. */
final class EventChecks {
    private static final String BREAK = "net/neoforged/neoforge/event/level/block/BreakBlockEvent";
    private static final String BLOCK = "net/neoforged/neoforge/event/level/BlockEvent";

    static boolean verify(LoadingModList mods, ClassLoader game) throws Exception {
        var allowed = new Properties();
        try (var in = EventChecks.class.getResourceAsStream("context.properties")) {
            if (in != null) allowed.load(in);
        }
        boolean context = !allowed.isEmpty();
        var verified = new HashSet<String>();
        for (var file : mods.getModFiles()) {
            var ids = file.getMods().stream().map(m -> m.getModId()).toList();
            if (ids.equals(java.util.List.of("minecraft")) || ids.equals(java.util.List.of("neoforge"))) continue;
            var path = file.getFile().getFilePath();
            if (context) {
                if (ids.size() != 1 || !Files.isRegularFile(path) || !verified.add(ids.getFirst()))
                    throw new IOException("Unexpected context mod " + ids);
                var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
                if (!HexFormat.of().formatHex(hash).equals(allowed.getProperty(ids.getFirst())))
                    throw new IOException("Unreviewed context mod or version " + ids);
            }
            if (!Files.isRegularFile(path)) continue;
            try (var jar = new JarInputStream(Files.newInputStream(path))) {
                for (var entry = jar.getNextJarEntry(); entry != null; entry = jar.getNextJarEntry()) {
                    if (!entry.getName().endsWith(".class")) continue;
                    for (var ref : ClassFile.of().parse(jar.readAllBytes()).constantPool()) {
                        if (!(ref instanceof MethodRefEntry method)) continue;
                        String owner = method.owner().asInternalName();
                        if (!BREAK.equals(owner) && !BLOCK.equals(owner)) continue;
                        String name = method.name().stringValue();
                        String descriptor = method.type().stringValue();
                        String symbol = ids + " " + entry.getName() + " uses " + owner + "." + name + descriptor;
                        if (context && (name.equals("getLevel") || name.equals("getPlayer"))) continue;
                        switch (name) {
                            case "getLevel", "getPlayer", "shouldNotifyClient", "setNotifyClient" ->
                                throw new UnsupportedOperationException(symbol + " (unmapped by Horizon)");
                            case "<init>" -> { continue; }
                        }
                        try {
                            var type = MethodType.fromMethodDescriptorString(descriptor, game);
                            var found = game.loadClass(owner.replace('/', '.')).getMethod(name, type.parameterArray());
                            if (found.getReturnType() != type.returnType()) throw new NoSuchMethodException();
                        } catch (ReflectiveOperationException | TypeNotPresentException e) {
                            throw new IllegalStateException(symbol + " (missing from NeoForge)", e);
                        }
                    }
                }
            }
        }
        if (!verified.equals(allowed.stringPropertyNames())) throw new IOException("Incomplete context mod set " + verified);
        return context;
    }
}
