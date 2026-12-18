package cn.gtemc.p2ponline.agent;

import cn.gtemc.p2ponline.agent.asm.ClassReader;
import cn.gtemc.p2ponline.agent.asm.ClassVisitor;
import cn.gtemc.p2ponline.agent.asm.ClassWriter;
import cn.gtemc.p2ponline.agent.asm.FieldVisitor;
import cn.gtemc.p2ponline.agent.asm.Label;
import cn.gtemc.p2ponline.agent.asm.MethodVisitor;
import cn.gtemc.p2ponline.agent.asm.Type;

import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;

import static cn.gtemc.p2ponline.agent.asm.Opcodes.*;

final class VanillaPatches extends ClassVisitor {
    private static final String BRIDGE = "cn/gtemc/p2ponline/agent/Bridge";
    private static final String ENTRY = "p2ponline$entry";
    private static final String UPDATE = "p2ponline$updateLauncher";
    private static final String LAUNCHER = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String LIST = "Ljava/util/List;";

    private final Properties names;
    private final String owner;
    private final Set<String> pending = new LinkedHashSet<>();
    private final Consumer<MethodVisitor> inject;
    private final boolean widget;
    private String missingMember;

    static byte[] patch(Properties names, String name, byte[] original) {
        ClassReader reader = new ClassReader(original);
        if (!reader.getClassName().equals(name)) {
            throw new IllegalArgumentException("Expected " + name + ", found " + reader.getClassName());
        }
        // Preserve game stack maps. Computing frames here would load classes during premain.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new VanillaPatches(writer, names, name), 0);
        return writer.toByteArray();
    }

    private VanillaPatches(ClassWriter writer, Properties names, String owner) {
        super(ASM9, writer);
        this.names = names;
        this.owner = owner;
        widget = owner.equals(names.getProperty("screen")) && names.getProperty("add") != null;
        if (owner.equals(names.getProperty("minecraft"))) {
            pending.add(required("tick") + "()V");
            inject = method -> {
                method.visitVarInsn(ALOAD, 0);
                method.visitMethodInsn(INVOKESTATIC, BRIDGE, "tick", "(Ljava/lang/Object;)V", false);
            };
        } else if (owner.equals(names.getProperty("screen"))) {
            String descriptor = required("initDesc");
            pending.add(required("init") + descriptor);
            if (names.getProperty("resize") != null) pending.add(required("resize") + descriptor);
            if (widget) {
                missingMember = required("add") + required("addDesc");
                inject = method -> {
                    method.visitVarInsn(ALOAD, 0);
                    method.visitMethodInsn(INVOKESPECIAL, owner, UPDATE, "()V", false);
                };
            } else {
                String buttons = required("buttons");
                missingMember = buttons + LIST;
                inject = method -> {
                    method.visitVarInsn(ALOAD, 0);
                    method.visitVarInsn(ALOAD, 0);
                    method.visitFieldInsn(GETFIELD, owner, buttons, LIST);
                    method.visitMethodInsn(INVOKESTATIC, BRIDGE, "launcher", LAUNCHER, false);
                    method.visitInsn(POP);
                };
            }
        } else if (owner.equals(names.getProperty("connection"))) {
            if (names.getProperty("address") != null) {
                pending.add(required("address") + "(Z)Ljava/lang/String;");
                inject = method -> {
                    method.visitVarInsn(ILOAD, 1);
                    method.visitMethodInsn(INVOKESTATIC, BRIDGE, "address", "(Ljava/lang/String;Z)Ljava/lang/String;", false);
                };
            } else {
                pending.add("channelActive(Lio/netty/channel/ChannelHandlerContext;)V");
                inject = method -> {
                    method.visitVarInsn(ALOAD, 1);
                    method.visitMethodInsn(INVOKESTATIC, BRIDGE, "login", "(Ljava/lang/Object;)V", false);
                };
            }
        } else {
            throw new IllegalArgumentException("Unsupported class " + owner);
        }
    }

    private String required(String key) {
        String value = names.getProperty(key);
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("Missing mapping " + key);
        return value;
    }

    @Override
    public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        if (widget && ENTRY.equals(name)) throw new IllegalArgumentException("Duplicate field " + ENTRY);
        if ((access & ACC_STATIC) == 0 && (name + descriptor).equals(missingMember)) missingMember = null;
        return super.visitField(access, name, descriptor, signature, value);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        if (name.startsWith("p2ponline$")) throw new IllegalArgumentException("Duplicate method " + name);
        String key = name + descriptor;
        boolean instance = (access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0;
        if (instance && key.equals(missingMember)) missingMember = null;
        if (!instance || !pending.remove(key)) return super.visitMethod(access, name, descriptor, signature, exceptions);

        // Some obfuscators drop even 'this' from the stack map at RETURN. Keep the body and
        // all its frames intact and run the hook in a straight-line wrapper with fresh locals.
        String body = "p2ponline$original$" + name;
        MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
        method.visitCode();
        method.visitVarInsn(ALOAD, 0);
        int slot = 1;
        for (Type arg : Type.getArgumentTypes(descriptor)) {
            method.visitVarInsn(arg.getOpcode(ILOAD), slot);
            slot += arg.getSize();
        }
        method.visitMethodInsn(INVOKESPECIAL, owner, body, descriptor, false);
        inject.accept(method);
        method.visitInsn(Type.getReturnType(descriptor).getOpcode(IRETURN));
        method.visitMaxs(0, 0);
        method.visitEnd();
        return super.visitMethod(ACC_PRIVATE | ACC_SYNTHETIC, body, descriptor, null, exceptions);
    }

    @Override
    public void visitEnd() {
        if (!pending.isEmpty()) throw new IllegalArgumentException("Missing method in " + owner + " " + pending);
        if (missingMember != null) throw new IllegalArgumentException("Missing member " + owner + "." + missingMember);
        if (widget) addLauncherMethod();
        super.visitEnd();
    }

    // Put both branches in a new method so the original init and resize need no new frames.
    private void addLauncherMethod() {
        String button = required("button");
        String type = "L" + button + ";";
        super.visitField(ACC_PRIVATE | ACC_SYNTHETIC, ENTRY, type, null, null).visitEnd();
        MethodVisitor method = super.visitMethod(ACC_PRIVATE | ACC_SYNTHETIC, UPDATE, "()V", null, null);
        method.visitCode();
        method.visitVarInsn(ALOAD, 0);
        method.visitFieldInsn(GETFIELD, owner, ENTRY, type);
        method.visitVarInsn(ASTORE, 1);
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ALOAD, 1);
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "launcher", LAUNCHER, false);
        method.visitTypeInsn(CHECKCAST, button);
        method.visitVarInsn(ASTORE, 2);
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ALOAD, 2);
        method.visitFieldInsn(PUTFIELD, owner, ENTRY, type);

        Label done = new Label();
        method.visitVarInsn(ALOAD, 2);
        method.visitJumpInsn(IFNULL, done);
        method.visitVarInsn(ALOAD, 2);
        method.visitVarInsn(ALOAD, 1);
        method.visitJumpInsn(IF_ACMPEQ, done);
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ALOAD, 2);
        String descriptor = required("addDesc");
        method.visitMethodInsn(INVOKEVIRTUAL, owner, required("add"), descriptor, false);
        if (!descriptor.endsWith(")V")) method.visitInsn(POP);
        method.visitLabel(done);
        method.visitFrame(F_APPEND, 2, new Object[]{button, button}, 0, null);
        method.visitInsn(RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
    }
}
