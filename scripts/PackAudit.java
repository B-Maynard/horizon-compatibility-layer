import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.TreeSet;
import java.util.jar.JarFile;

/** Match the top-level method references checked by the embedded break event adapter. */
class PackAudit {
    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in));
        var reader = ClassFile.of();
        for (String hash; (hash = input.readLine()) != null;) {
            var refs = new TreeSet<String>();
            try (var jar = new JarFile(hash + ".jar", false)) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (!entry.getName().endsWith(".class")) continue;
                    try (var stream = jar.getInputStream(entry)) {
                        for (var constant : reader.parse(stream.readAllBytes()).constantPool()) {
                            if (!(constant instanceof MethodRefEntry ref)) continue;
                            switch (ref.owner().asInternalName()) {
                                case "net/neoforged/neoforge/event/level/block/BreakBlockEvent" ->
                                    refs.add("BreakBlockEvent." + ref.name().stringValue());
                                case "net/neoforged/neoforge/event/level/BlockEvent" ->
                                    refs.add("BlockEvent." + ref.name().stringValue());
                            }
                        }
                    }
                }
            }
            System.out.println(hash + "\t" + String.join(" ", refs));
        }
    }
}
