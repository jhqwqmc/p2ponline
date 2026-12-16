package cn.gtemc.p2ponline.buildlogic;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.util.Set;

public final class CheckBytecode {
    private static final Set<String> CLASS_LOOKUPS = Set.of(
            "forName", "newInstance",
            "getField", "getFields", "getDeclaredField", "getDeclaredFields",
            "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
            "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors",
            "getDeclaredClasses", "getDeclaredAnnotations", "getAnnotation", "getAnnotations"
    );

    private CheckBytecode() {
    }

    public static void verify(byte[] bytes, int major, String path) {
        var model = ClassFile.of().parse(bytes);
        if (model.majorVersion() != major || model.minorVersion() != 0) {
            throw new IllegalStateException(path + " must target Java " + (major - 44));
        }

        for (var method : model.methods()) {
            if ((method.flags().flagsMask() & ClassFile.ACC_NATIVE) != 0) {
                throw new IllegalStateException(path + " declares a native method");
            }
        }

        // The constant pool also covers method references used by lambdas
        for (var entry : model.constantPool()) {
            if (entry instanceof ClassEntry type) {
                String name = type.asInternalName();
                if (name.contains("java/lang/reflect/")
                        || name.startsWith("com/sun/net/httpserver/")
                        || name.equals("java/awt/Desktop")) {
                    throw new IllegalStateException(path + " references " + name);
                }
            } else if (entry instanceof MemberRefEntry ref) {
                String owner = ref.owner().asInternalName();
                String name = ref.name().stringValue();
                if (isRuntimeLookup(owner, name)) {
                    throw new IllegalStateException(path + " uses runtime lookup " + owner + "." + name);
                }
            }
        }
    }

    private static boolean isRuntimeLookup(String owner, String name) {
        return switch (owner) {
            case "java/lang/Class" -> CLASS_LOOKUPS.contains(name);
            case "java/lang/ClassLoader" -> name.equals("loadClass");
            case "java/lang/invoke/MethodHandles" -> name.endsWith("LookupIn");
            case "java/lang/invoke/MethodHandles$Lookup" ->
                    name.startsWith("find") || name.startsWith("unreflect") || name.startsWith("define");
            default -> false;
        };
    }
}
