package cn.gtemc.p2ponline.config;

import com.github.jezza.Toml;
import com.github.jezza.TomlTable;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;

public final class ConfigFiles {
    public static final Path CLIENT = Paths.get("config", "p2ponline", "client.toml");

    private ConfigFiles() {
    }

    public static TomlTable read(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            reader.mark(1);
            if (reader.read() != '\ufeff') reader.reset();
            return Toml.into(reader, new TomlTable(new SettingsMap()));
        }
    }

    public static boolean customOnly(TomlTable config) throws IOException {
        Object value = config.get("customOnly");
        if (value == null) return false;
        if (value instanceof Boolean) return (boolean) value;
        throw new IOException("Expected a boolean for customOnly");
    }

    // Jezza allows reassigning keys of the same type
    private static final class SettingsMap extends HashMap<String, Object> {
        @Override
        public Object put(String key, Object value) {
            if (containsKey(key)) throw new IllegalArgumentException("Duplicate key " + key);
            return super.put(key, value);
        }
    }
}
