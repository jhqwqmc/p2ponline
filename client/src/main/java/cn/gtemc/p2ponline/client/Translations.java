package cn.gtemc.p2ponline.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

final class Translations {
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2,3}_[a-z]{2,4}");
    private static final Properties REGIONS = read("regions", null);
    private static final Translations ENGLISH = new Translations(read("lang/en_us", null));
    private static final Map<String, Translations> CACHE = new ConcurrentHashMap<>();
    private final Properties labels;

    private Translations(Properties labels) {
        this.labels = labels;
    }

    private static Properties read(String name, Properties defaults) {
        String path = "/p2ponline/" + name + ".properties";
        try (InputStream stream = Translations.class.getResourceAsStream(path)) {
            if (stream == null && defaults != null) return defaults;
            if (stream == null) throw new IllegalStateException("Missing language resource " + path);
            Properties labels = new Properties(defaults);
            labels.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
            return labels;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load " + path, e);
        }
    }

    static Translations forLanguage(String code) {
        if (code == null) return ENGLISH;
        String id = code.toLowerCase(Locale.ROOT).replace('-', '_');
        String locale = REGIONS.getProperty(id, id);
        if ("en_us".equals(locale) || !LOCALE.matcher(locale).matches()) return ENGLISH;
        return CACHE.computeIfAbsent(locale, key -> new Translations(read("lang/" + key, ENGLISH.labels)));
    }

    String text(String key, Object... args) {
        String value = labels.getProperty(key, key);
        return args.length == 0 ? value : String.format(Locale.ROOT, value, args);
    }
}
