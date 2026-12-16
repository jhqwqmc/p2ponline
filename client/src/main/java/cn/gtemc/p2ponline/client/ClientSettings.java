package cn.gtemc.p2ponline.client;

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
    private boolean autoHost = true;
    private Level level = Level.OFF;

    ClientSettings() {
        this(Paths.get("config", "p2ponline", "client.properties"));
    }

    ClientSettings(Path file) {
        this.file = file;
        if (file == null) return;
        try (InputStream in = Files.newInputStream(file)) {
            Properties values = new Properties();
            values.load(in);
            backup = Boolean.parseBoolean(values.getProperty("backup", "").trim());
            relayOnly = Boolean.parseBoolean(values.getProperty("relayOnly", "").trim());
            autoHost = !"false".equalsIgnoreCase(values.getProperty("autoHost", "").trim());
            level = Level.parse(values.getProperty("logLevel", "").trim());
        } catch (NoSuchFileException missing) {
            // Created when the player changes a setting
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            LogManager.getLogger("p2ponline").warn("Could not load settings from " + file, e);
        }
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

    private boolean save() {
        if (file == null) return true;
        String text = "backup=" + backup + "\n"
                + "relayOnly=" + relayOnly + "\n"
                + "autoHost=" + autoHost + "\n"
                + "logLevel=" + level.name() + "\n";
        try {
            write(text);
            return true;
        } catch (IOException | SecurityException e) {
            LogManager.getLogger("p2ponline").warn("Could not save settings to " + file, e);
            return false;
        }
    }

    private void write(String text) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        if (directory == null) throw new IOException("Missing settings directory");
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "client-", ".tmp");
        try {
            Files.write(temporary, text.getBytes(StandardCharsets.US_ASCII));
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
