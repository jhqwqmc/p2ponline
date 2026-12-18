package cn.gtemc.p2ponline.agent;

import net.minecraft.client.ClientBrandRetriever;
import org.apache.logging.log4j.LogManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

public final class Agent {
    private static final String MAIN = "net.minecraft.client.main.Main";
    private static final String ROOT = "META-INF/p2ponline/";
    private static boolean reported;

    private Agent() {
    }

    public static void premain(String options, Instrumentation instrumentation) {
        try {
            if (!vanillaLaunch()) {
                error("expected vanilla Minecraft without loaders or other agents");
                return;
            }
            Path game = gameJar();
            String hash = sha1(game);
            String directory = ROOT + hash + "/";
            Properties names = new Properties();
            try (InputStream in = Agent.class.getResourceAsStream("/" + directory + "hooks.properties")) {
                if (in == null) {
                    error("modified or unsupported Minecraft client");
                    return;
                }
                names.load(in);
            }
            if (!vanillaLibraries(game, names)) {
                error("unexpected or modified Minecraft libraries");
                return;
            }
            // The brand helper has a stable name even in obfuscated clients. Do not load Minecraft yet.
            if (!"vanilla".equals(ClientBrandRetriever.getClientModName())) {
                error("Minecraft reported a non-vanilla client brand");
                return;
            }
            Patches patches = new Patches(instrumentation, game, names);
            URL jar = Agent.class.getProtectionDomain().getCodeSource().getLocation();
            URLClassLoader client = new URLClassLoader(new URL[]{
                    new URL("jar:" + jar + "!/" + directory),
                    new URL("jar:" + jar + "!/" + ROOT + "common/")
            }, Agent.class.getClassLoader());
            instrumentation.addTransformer(patches);
            Bridge.enable(client);
        } catch (Throwable failure) {
            // An uncaught exception from premain would prevent the game from starting.
            error("could not verify or prepare the vanilla client (" + failure.getClass().getSimpleName() + ")");
        }
    }

    private static boolean vanillaLaunch() {
        String command = System.getProperty("sun.java.command", "");
        if (!(command.equals(MAIN) || command.startsWith(MAIN + " "))
                || System.getProperty("java.system.class.loader") != null
                || Agent.class.getClassLoader() != ClassLoader.getSystemClassLoader()) return false;
        int agents = 0;
        for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (arg.startsWith("-javaagent:")) agents++;
            if (arg.startsWith("-agentlib:") || arg.startsWith("-agentpath:") || arg.startsWith("-Xbootclasspath")
                    || arg.startsWith("--patch-module") || arg.startsWith("--module-path")) return false;
        }
        return agents == 1;
    }

    private static Path gameJar() throws Exception {
        Enumeration<URL> resources = ClassLoader.getSystemResources(MAIN.replace('.', '/') + ".class");
        URL main = resources.nextElement();
        if (resources.hasMoreElements() || !"jar".equals(main.getProtocol())) throw new IOException();
        URL location = ((JarURLConnection) main.openConnection()).getJarFileURL();
        return Paths.get(location.toURI()).toRealPath();
    }

    private static boolean vanillaLibraries(Path game, Properties names) throws Exception {
        Set<String> allowed = new HashSet<>(Arrays.asList(names.getProperty("libraries").split(",")));
        Path agent = Paths.get(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
        boolean found = false;
        for (String entry : System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator), -1)) {
            Path path = Paths.get(entry).toRealPath();
            // Java 8 appends the agent itself to java.class.path.
            if (path.equals(agent)) continue;
            if (path.equals(game)) {
                if (found) return false;
                found = true;
            } else if (!Files.isRegularFile(path) || !allowed.contains(sha1(path))) {
                return false;
            }
        }
        return found;
    }

    // Use the same content identifiers as the official version manifests.
    private static String sha1(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        byte[] block = new byte[65536];
        try (InputStream stream = Files.newInputStream(path)) {
            int count;
            while ((count = stream.read(block)) != -1) digest.update(block, 0, count);
        }
        StringBuilder result = new StringBuilder(40);
        for (byte b : digest.digest()) result.append(Integer.toHexString(256 | (b & 255)), 1, 3);
        return result.toString();
    }

    static synchronized void error(String reason) {
        if (reported) return;
        reported = true;
        String message = "[P2P Online] Agent disabled: " + reason;
        try {
            LogManager.getLogger("p2ponline").error(message);
        } catch (Throwable unavailable) {
            // A different launcher's system class loader might not expose game logging.
            System.err.println("[ERROR] " + message);
        }
    }

    private static final class Patches implements ClassFileTransformer {
        private final Instrumentation instrumentation;
        private final URL source;
        private final Map<String, byte[]> originals = new HashMap<>();
        private final Map<String, byte[]> patched = new HashMap<>();

        Patches(Instrumentation instrumentation, Path path, Properties names) throws IOException {
            this.instrumentation = instrumentation;
            source = path.toUri().toURL();
            // Prepare all changes up front. A bad mapping must not leave a partially patched game.
            try (JarFile jar = new JarFile(path.toFile())) {
                for (String key : Arrays.asList("minecraft", "screen", "connection")) {
                    String name = names.getProperty(key);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    try (InputStream in = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
                        byte[] bytes = new byte[8192];
                        int n;
                        while ((n = in.read(bytes)) != -1) buffer.write(bytes, 0, n);
                    }
                    byte[] original = buffer.toByteArray();
                    originals.put(name, original);
                    patched.put(name, VanillaPatches.patch(names, name, original));
                }
            }
            for (Class<?> type : instrumentation.getAllLoadedClasses()) {
                if (originals.containsKey(type.getName().replace('.', '/'))) throw new IOException();
            }
        }

        @Override
        public synchronized byte[] transform(ClassLoader loader, String name, Class<?> current,
                                              ProtectionDomain domain, byte[] bytes) {
            byte[] expected = originals.remove(name);
            if (expected == null) return null;
            if (loader != Agent.class.getClassLoader() || domain == null || domain.getCodeSource() == null
                    || !source.equals(domain.getCodeSource().getLocation()) || !Arrays.equals(expected, bytes)) {
                originals.clear();
                instrumentation.removeTransformer(this);
                Bridge.disable("game classes changed during startup");
                return null;
            }
            if (originals.isEmpty()) instrumentation.removeTransformer(this);
            return patched.remove(name);
        }
    }
}
