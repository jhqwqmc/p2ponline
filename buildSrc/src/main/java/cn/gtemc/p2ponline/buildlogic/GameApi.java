package cn.gtemc.p2ponline.buildlogic;

import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.MappingUtil;
import net.fabricmc.mappingio.MappingVisitor;
import net.fabricmc.mappingio.adapter.ForwardingMappingVisitor;
import net.fabricmc.mappingio.adapter.MappingSourceNsSwitch;
import net.fabricmc.mappingio.format.MappingFormat;
import net.fabricmc.mappingio.tree.MappingTreeView;
import net.fabricmc.mappingio.tree.MemoryMappingTree;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.tukaani.xz.LZMAInputStream;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.Deflater;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class GameApi {
    // Minecraft Development needs the original method bodies to check mixin injection points
    private static final Set<String> MIXIN_TARGETS = Set.of(
            "net/minecraft/class_310", "net/minecraft/client/Minecraft",
            "net/minecraft/class_437", "net/minecraft/client/gui/screens/Screen",
            "net/minecraft/class_2535", "net/minecraft/network/Connection"
    );

    private static final Set<String> LOGIN_SCREENS = Set.of(
            "net/minecraft/client/multiplayer/GuiConnecting",
            "net/minecraft/client/gui/GuiConnecting",
            "net/minecraft/client/gui/screen/ConnectingScreen"
    );

    private GameApi() {
    }

    public static void generate(String namespace, Path client, Path mappings, Path official, Path output)
            throws IOException {
        var names = readMappings(namespace, mappings, official, false);
        if ("srg".equals(namespace)) {
            // Forge uses Mojang's class names with MCPConfig member names
            readOfficialClassNames(official, names);
        }

        // Inherited members can only be remapped once the full hierarchy is known
        var declarations = new TreeMap<String, byte[]>();
        collect(client, names, declarations);
        if ("legacy".equals(namespace)) {
            collect(mappings, names, declarations);
        }
        if (declarations.isEmpty()) {
            throw new IOException("No classes in " + client);
        }

        Files.createDirectories(output.toAbsolutePath().getParent());
        try (var jar = new JarOutputStream(Files.newOutputStream(output))) {
            jar.setLevel(Deflater.BEST_SPEED);
            for (var type : declarations.entrySet()) {
                var writer = new ClassWriter(0);
                new ClassReader(type.getValue()).accept(new ClassRemapper(writer, names), 0);

                var entry = new JarEntry(names.map(type.getKey()) + ".class");
                entry.setTime(0);
                jar.putNextEntry(entry);
                jar.write(writer.toByteArray());
                jar.closeEntry();
            }
        }
    }

    private static void readOfficialClassNames(Path official, Names names) throws IOException {
        var classes = new MemoryMappingTree();
        MappingReader.read(official, MappingFormat.PROGUARD_FILE, new ForwardingMappingVisitor(classes) {
            @Override
            public boolean visitField(String name, String desc) {
                return false;
            }

            @Override
            public boolean visitMethod(String name, String desc) {
                return false;
            }
        });

        for (var type : classes.getClasses()) {
            names.classes.put(type.getDstName(0), type.getSrcName());
        }
    }

    static Names readMappings(String namespace, Path mappings, Path official, boolean reverse) throws IOException {
        var tree = new MemoryMappingTree();
        boolean forgeLogin = "mcp".equals(namespace);
        MappingVisitor visitor = new ForwardingMappingVisitor(tree) {
            @Override
            public boolean visitMethodArg(int position, int index, String name) {
                return false;
            }

            @Override
            public boolean visitMethodVar(int index, int slot, int start, int end, String name) {
                return false;
            }
        };

        switch (namespace) {
            case "official" -> MappingReader.read(official, MappingFormat.PROGUARD_FILE,
                    new MappingSourceNsSwitch(visitor, MappingUtil.NS_TARGET_FALLBACK));
            case "legacy", "mcp", "srg", "intermediary" -> {
                boolean legacy = "legacy".equals(namespace);
                if (reverse) {
                    visitor = new MappingSourceNsSwitch(visitor,
                            "intermediary".equals(namespace) ? namespace : MappingUtil.NS_TARGET_FALLBACK);
                }
                try (var zip = new ZipFile(mappings.toFile())) {
                    var entry = switch (namespace) {
                        case "legacy" -> zip.stream()
                                .filter(e -> e.getName().startsWith("deobfuscation_data-"))
                                .filter(e -> e.getName().endsWith(".lzma"))
                                .findFirst()
                                .orElse(null);
                        case "intermediary" -> zip.getEntry("mappings/mappings.tiny");
                        default -> zip.getEntry("config/joined.tsrg");
                    };
                    if (entry == null) {
                        throw new IOException("Missing " + namespace + " mappings in " + mappings);
                    }
                    if (legacy) {
                        forgeLogin = entry.getName().startsWith("deobfuscation_data-1.12.");
                    }

                    try (var raw = zip.getInputStream(entry);
                         var text = new BufferedReader(new InputStreamReader(
                                 legacy ? new LZMAInputStream(raw) : raw, UTF_8))) {
                        if (legacy) {
                            MappingReader.read(text, MappingFormat.SRG_FILE, visitor);
                        } else {
                            MappingReader.read(text, visitor);
                        }
                    }
                }
            }
            default -> throw new IOException("Unknown game namespace: " + namespace);
        }
        if (tree.getClasses().isEmpty()) {
            throw new IOException("Empty " + namespace + " mappings");
        }
        return new Names(tree, forgeLogin);
    }

    private static void collect(Path input, Names names, Map<String, byte[]> declarations) throws IOException {
        try (var zip = new ZipFile(input.toFile())) {
            for (var entries = zip.entries(); entries.hasMoreElements(); ) {
                var entry = entries.nextElement();
                String path = entry.getName();
                if (!path.endsWith(".class") || path.startsWith("META-INF/") || path.equals("module-info.class")) {
                    continue;
                }

                byte[] bytes;
                try (var in = zip.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                }
                var reader = new ClassReader(bytes);
                String name = reader.getClassName();
                if (declarations.containsKey(name)) {
                    continue;
                }

                names.addParents(reader, UnaryOperator.identity());

                String owner = names.map(name);
                declarations.put(name, MIXIN_TARGETS.contains(owner) ? bytes : createStub(reader, names, owner));
            }
        }
    }

    private static byte[] createStub(ClassReader reader, Names names, String owner) {
        boolean loginScreen = names.forgeLogin && LOGIN_SCREENS.contains(owner);
        var writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public FieldVisitor visitField(int access, String field, String desc, String sig, Object value) {
                if ((access & Opcodes.ACC_PRIVATE) != 0) {
                    // The Forge access transformer makes this login screen field public at runtime
                    if (!loginScreen
                            || !"field_146371_g".equals(names.mapFieldName(reader.getClassName(), field, desc))) {
                        return null;
                    }
                    access = (access & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PUBLIC;
                }
                return super.visitField(access, field, desc, sig, value);
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] exceptions) {
                if ((access & Opcodes.ACC_PRIVATE) != 0 || name.equals("<clinit>")) {
                    return null;
                }
                return super.visitMethod(access, name, desc, sig, exceptions);
            }

            @Override
            public void visitEnd() {
                // Forge 1.12–1.16 adds this getter in its client patches
                if (names.forgeLogin && "net/minecraft/network/NetworkManager".equals(owner)) {
                    super.visitMethod(Opcodes.ACC_PUBLIC, "channel", "()Lio/netty/channel/Channel;", null, null)
                            .visitEnd();
                }
                super.visitEnd();
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return writer.toByteArray();
    }

    static final class Names extends Remapper {
        final MappingTreeView members;
        final boolean forgeLogin;
        final Map<String, String> classes = new HashMap<>();
        final Map<String, List<String>> parents = new HashMap<>();

        Names(MappingTreeView mappings, boolean forgeLogin) {
            super(Opcodes.ASM9);
            members = mappings;
            this.forgeLogin = forgeLogin;
            for (var type : mappings.getClasses()) {
                if (type.getDstName(0) != null) {
                    classes.put(type.getSrcName(), type.getDstName(0));
                }
            }
        }

        void addParents(ClassReader reader, UnaryOperator<String> toSource) {
            var bases = new ArrayList<String>();
            if (reader.getSuperName() != null) {
                bases.add(toSource.apply(reader.getSuperName()));
            }
            for (String parent : reader.getInterfaces()) {
                bases.add(toSource.apply(parent));
            }
            parents.put(toSource.apply(reader.getClassName()), bases);
        }

        @Override
        public String map(String name) {
            String mapped = classes.get(name);
            if (mapped != null) {
                return mapped;
            }

            int inner = name.lastIndexOf('$');
            return inner < 0 ? name : map(name.substring(0, inner)) + name.substring(inner);
        }

        @Override
        public String mapMethodName(String owner, String name, String desc) {
            if (name.startsWith("<")) {
                return name;
            }
            return member(owner, name, desc, true);
        }

        @Override
        public String mapRecordComponentName(String owner, String name, String desc) {
            return mapFieldName(owner, name, desc);
        }

        @Override
        public String mapFieldName(String owner, String name, String desc) {
            return member(owner, name, desc, false);
        }

        private String member(String owner, String name, String desc, boolean method) {
            var mapping = method ? members.getMethod(owner, name, desc) : members.getField(owner, name, desc);
            if (mapping != null && mapping.getDstName(0) != null) {
                return mapping.getDstName(0);
            }

            for (String parent : parents.getOrDefault(owner, List.of())) {
                String inherited = member(parent, name, desc, method);
                if (!inherited.equals(name)) {
                    return inherited;
                }
            }
            return name;
        }
    }
}
