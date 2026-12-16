package cn.gtemc.p2ponline.client;

import cn.gtemc.p2ponline.config.ConfigFiles;
import com.github.jezza.TomlTable;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;

final class ClientSettings {
    private final Path file;
    private boolean backup;
    private boolean relayOnly;
    private boolean customOnly;
    private boolean invalidFile;
    private boolean autoHost = true;
    private Level level = Level.OFF;

    ClientSettings() {
        this(ConfigFiles.CLIENT);
    }

    ClientSettings(Path file) {
        this.file = file;
        if (file == null) return;
        try {
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                importProperties(file.resolveSibling("client.properties"));
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.write(file, contents(), StandardOpenOption.CREATE_NEW);
                return;
            }
            TomlTable values = ConfigFiles.read(file);
            customOnly = ConfigFiles.customOnly(values);
            backup = Boolean.TRUE.equals(values.get("backup"));
            relayOnly = Boolean.TRUE.equals(values.get("relayOnly"));
            autoHost = !Boolean.FALSE.equals(values.get("autoHost"));
            Object logLevel = values.get("logLevel");
            if (logLevel instanceof String) level = Level.parse((String) logLevel);
        } catch (IOException | RuntimeException e) {
            invalidFile = Files.isRegularFile(file);
            LogManager.getLogger("p2ponline").warn("Could not load settings from " + file, e);
        }
    }

    private void importProperties(Path previous) throws IOException {
        if (!Files.isRegularFile(previous)) return;
        Properties values = new Properties();
        try (InputStream in = Files.newInputStream(previous)) {
            values.load(in);
        }
        backup = Boolean.parseBoolean(values.getProperty("backup", "").trim());
        relayOnly = Boolean.parseBoolean(values.getProperty("relayOnly", "").trim());
        autoHost = !"false".equalsIgnoreCase(values.getProperty("autoHost", "").trim());
        level = Level.parse(values.getProperty("logLevel", "").trim());
    }

    boolean backup() {
        return backup;
    }

    boolean relayOnly() {
        return relayOnly;
    }

    boolean autoHost() {
        return autoHost;
    }

    Level level() {
        return level;
    }

    boolean setBackup(boolean value) {
        backup = value;
        return save();
    }

    boolean setRelayOnly(boolean value) {
        relayOnly = value;
        return save();
    }

    boolean setAutoHost(boolean value) {
        autoHost = value;
        return save();
    }

    boolean setLevel(Level value) {
        level = value == null ? Level.OFF : value;
        return save();
    }

    private byte[] contents() {
        String text = "backup = " + backup + "\n"
                + "relayOnly = " + relayOnly + "\n"
                + "customOnly = " + customOnly + "\n"
                + "autoHost = " + autoHost + "\n"
                + "logLevel = \"" + level.name() + "\"\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private boolean save() {
        if (file == null) return true;
        if (invalidFile) return false;
        try {
            write();
            return true;
        } catch (IOException | SecurityException e) {
            LogManager.getLogger("p2ponline").warn("Could not save settings to " + file, e);
            return false;
        }
    }

    private void write() throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        if (directory == null) throw new IOException("Missing settings directory");
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "client-", ".tmp");
        try {
            Files.write(temporary, contents());
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    enum Level {
        OFF, BASIC, DEBUG;

        static Level parse(String value) {
            for (Level level : values()) {
                if (level.name().equalsIgnoreCase(value)) return level;
            }
            return OFF;
        }
    }
}
