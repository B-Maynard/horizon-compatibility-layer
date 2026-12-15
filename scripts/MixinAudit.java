import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/** Read injection metadata with JDK 25. The scanned classes are never defined. */
class MixinAudit {
    private static String name(Annotation a) {
        var type = a.className().stringValue();
        return type.substring(type.lastIndexOf('/') + 1, type.length() - 1);
    }

    private static String value(AnnotationValue v) {
        return switch (v) {
            case AnnotationValue.OfString s -> s.stringValue();
            case AnnotationValue.OfAnnotation a -> name(a.annotation()) + "(" +
                    a.annotation().elements().stream().map(e -> e.name().stringValue() + "=" + value(e.value()))
                            .collect(Collectors.joining(", ")) + ")";
            case AnnotationValue.OfArray a -> a.values().stream().map(MixinAudit::value)
                    .collect(Collectors.joining(" | "));
            case AnnotationValue.OfClass c -> c.className().stringValue();
            case AnnotationValue.OfEnum e -> e.constantName().stringValue();
            case AnnotationValue.OfConstant c -> String.valueOf(c.resolvedValue());
        };
    }

    private static String get(Annotation a, String key) {
        return a.elements().stream().filter(e -> e.name().equalsString(key)).findFirst()
                .map(e -> value(e.value())).orElse("");
    }

    private static String field(String text) {
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in));
        var parser = ClassFile.of();
        for (String line; (line = reader.readLine()) != null;) {
            var keys = line.split("\\t");
            try (var jar = new JarFile(keys[1], false)) {
                for (int i = 2; i < keys.length; i++) {
                    var entry = jar.getJarEntry(keys[i].replace('.', '/') + ".class");
                    if (entry == null) continue;
                    try (var bytes = jar.getInputStream(entry)) {
                        var clazz = parser.parse(bytes.readAllBytes());
                        for (var method : clazz.methods()) {
                            var annotations = new ArrayList<Annotation>();
                            method.findAttribute(Attributes.runtimeVisibleAnnotations())
                                    .ifPresent(a -> annotations.addAll(a.annotations()));
                            method.findAttribute(Attributes.runtimeInvisibleAnnotations())
                                    .ifPresent(a -> annotations.addAll(a.annotations()));
                            for (var a : annotations) {
                                var type = a.className().stringValue();
                                if (!type.startsWith("Lorg/spongepowered/asm/mixin/") &&
                                        !type.startsWith("Lcom/llamalad7/mixinextras/")) continue;
                                if (List.of("Shadow", "Unique", "Final", "Mutable", "Dynamic").contains(name(a))) continue;
                                String target = get(a, "method");
                                if (target.isEmpty()) target = get(a, "value");
                                if (target.isEmpty() && "Overwrite".equals(name(a))) target = method.methodName().stringValue();
                                System.out.println(String.join("\t", keys[0], keys[i],
                                        method.methodName().stringValue() + method.methodType().stringValue(),
                                        name(a), field(target), field(get(a, "at")), field(get(a, "require"))));
                            }
                        }
                    }
                }
            }
        }
    }
}
