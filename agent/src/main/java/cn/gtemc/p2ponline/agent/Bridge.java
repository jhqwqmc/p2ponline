package cn.gtemc.p2ponline.agent;

import java.util.ServiceLoader;

public final class Bridge {
    private static volatile Hooks hooks;
    private static ClassLoader pending;

    private Bridge() {
    }

    static synchronized void enable(ClassLoader loader) {
        pending = loader;
    }

    static synchronized void disable(String reason) {
        pending = null;
        hooks = null;
        Agent.error(reason);
    }

    // Game types resolve only after the transformer is installed.
    private static Hooks client() {
        Hooks active = hooks;
        if (active != null) return active;
        synchronized (Bridge.class) {
            if (pending != null) {
                ClassLoader loader = pending;
                pending = null;
                Hooks loaded = ServiceLoader.load(Hooks.class, loader).iterator().next();
                if (loaded.modified()) {
                    disable("Minecraft reported a modified client");
                    return null;
                }
                hooks = loaded;
            }
            return hooks;
        }
    }

    public static void tick(Object minecraft) {
        try {
            Hooks active = client();
            if (active != null) active.tick(minecraft);
        } catch (Throwable failure) {
            disable("client tick failed (" + failure + ")");
        }
    }

    public static Object launcher(Object screen, Object previous) {
        try {
            Hooks active = client();
            if (active != null) return active.launcher(screen, previous);
        } catch (Throwable failure) {
            disable("menu integration failed (" + failure + ")");
        }
        return null;
    }

    public static void login(Object context) {
        try {
            Hooks active = client();
            if (active != null) active.login(context);
        } catch (Throwable failure) {
            disable("login integration failed (" + failure + ")");
        }
    }

    public static String address(String original, boolean logIps) {
        try {
            Hooks active = client();
            if (active != null) return active.address(original, logIps);
        } catch (Throwable failure) {
            disable("address formatting failed (" + failure + ")");
        }
        return original;
    }
}
