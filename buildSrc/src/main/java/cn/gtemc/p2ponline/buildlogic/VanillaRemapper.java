package cn.gtemc.p2ponline.buildlogic;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.zip.ZipFile;

/** Converts an adapter compiled against GameApi back to the original client namespace. */
public final class VanillaRemapper extends Remapper {
    private final GameApi.Names names;

    public VanillaRemapper(String namespace, Path mappings, Path client, List<byte[]> adapters) throws IOException {
        super(Opcodes.ASM9);
        if ("official".equals(namespace)) {
            names = null;
            return;
        }
        names = GameApi.readMappings(namespace, mappings, null, true);

        // Both the adapter overrides and their client ancestors must use the compile-time names.
        var compiled = new HashMap<String, String>();
        names.classes.forEach((source, target) -> compiled.put(target, source));
        try (var zip = new ZipFile(client.toFile())) {
            for (var entries = zip.entries(); entries.hasMoreElements(); ) {
                var entry = entries.nextElement();
                String path = entry.getName();
                if (!path.endsWith(".class") || path.startsWith("META-INF/") || path.equals("module-info.class")) {
                    continue;
                }
                try (var in = zip.getInputStream(entry)) {
                    names.addParents(new ClassReader(in), name -> compiled.getOrDefault(name, name));
                }
            }
        }
        for (byte[] bytes : adapters) {
            names.addParents(new ClassReader(bytes), UnaryOperator.identity());
        }
    }

    public byte[] remap(byte[] bytes) {
        if (names == null) {
            return bytes;
        }
        var writer = new ClassWriter(0);
        // ASM's LambdaMetafactory handling also routes the SAM name through mapMethodName.
        new ClassReader(bytes).accept(new ClassRemapper(writer, this), 0);
        return writer.toByteArray();
    }

    @Override
    public String map(String name) {
        return names == null ? name : names.map(name);
    }

    @Override
    public String mapMethodName(String owner, String name, String desc) {
        return names == null ? name : names.mapMethodName(owner, name, desc);
    }

    @Override
    public String mapFieldName(String owner, String name, String desc) {
        return names == null ? name : names.mapFieldName(owner, name, desc);
    }

    @Override
    public String mapRecordComponentName(String owner, String name, String desc) {
        return mapFieldName(owner, name, desc);
    }
}
