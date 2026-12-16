package cn.gtemc.p2ponline.buildlogic;

import groovy.json.JsonOutput;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

@CacheableTask
public abstract class LanguageResources extends DefaultTask {
    private static final Pattern ARGUMENT = Pattern.compile("%.");

    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getSourceDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract FileSystemOperations getFiles();

    @TaskAction
    public void generate() throws IOException {
        Path source = getSourceDirectory().get().getAsFile().toPath();
        Path output = getOutputDirectory().get().getAsFile().toPath();
        var locales = loadLocales(source);

        getFiles().delete(spec -> spec.delete(output));
        for (var entry : locales.entrySet()) {
            writeLocale(output, entry.getKey(), entry.getValue());
        }
    }

    private static Map<String, Properties> loadLocales(Path source) throws IOException {
        var locales = new TreeMap<String, Properties>();
        try (var files = Files.list(source.resolve("lang"))) {
            for (Path path : files.filter(p -> p.toString().endsWith(".properties")).toList()) {
                String name = path.getFileName().toString();
                locales.put(name.substring(0, name.indexOf('.')), load(path));
            }
        }

        var english = locales.get("en_us");
        locales.forEach((code, labels) -> validate(code, labels, english));

        var regions = load(source.resolve("regions.properties"));
        for (String code : regions.stringPropertyNames()) {
            var labels = locales.get(regions.getProperty(code));
            if (labels == null || locales.putIfAbsent(code, labels) != null) {
                throw new IllegalArgumentException("Invalid locale alias " + code);
            }
        }
        return locales;
    }

    private static Properties load(Path path) throws IOException {
        var entries = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            entries.load(reader);
        }
        return entries;
    }

    private static void validate(String locale, Properties labels, Properties english) {
        if (!labels.keySet().equals(english.keySet())) {
            var missing = english.stringPropertyNames().stream()
                    .filter(key -> !labels.containsKey(key))
                    .toList();
            var extra = labels.stringPropertyNames().stream()
                    .filter(key -> !english.containsKey(key))
                    .toList();
            throw new IllegalArgumentException(locale + " missing " + missing + ", extra " + extra);
        }

        for (String key : english.stringPropertyNames()) {
            String text = labels.getProperty(key);
            var expected = arguments(english.getProperty(key));
            if (text.isBlank() || !expected.equals(arguments(text))) {
                throw new IllegalArgumentException(locale + " invalid translation for " + key);
            }
        }
    }

    private static List<String> arguments(String text) {
        return ARGUMENT.matcher(text).results()
                .map(MatchResult::group)
                .toList();
    }

    private static void writeLocale(Path output, String code, Properties labels) throws IOException {
        String description = labels.getProperty("mod.description");
        writeJson(output, "fabric", code, Map.of(
                "modmenu.nameTranslation.p2ponline", labels.getProperty("mod.name"),
                "modmenu.summaryTranslation.p2ponline", description,
                "modmenu.descriptionTranslation.p2ponline", description
        ));

        // The old FML mod list and the newer NeoForge screen use different keys
        writeJson(output, "neoforge", code, Map.of(
                "fml.menu.mods.info.description.p2ponline", description,
                "neoforge.screen.mods.info.description.p2ponline", description
        ));

        String legacy = "p2ponline.description=" + description;
        write(output, "forge", code + ".lang", legacy);

        int region = code.indexOf('_') + 1;
        String mixed = code.substring(0, region) + code.substring(region).toUpperCase(Locale.ROOT);
        write(output, "forgeLegacy", mixed + ".lang", legacy);
    }

    private static void writeJson(Path output, String loader, String code, Map<String, String> labels)
            throws IOException {
        write(output, loader, code + ".json", JsonOutput.toJson(new TreeMap<>(labels)));
    }

    private static void write(Path output, String loader, String name, String content) throws IOException {
        Path directory = output.resolve(loader).resolve("assets/p2ponline/lang");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(name), content + "\n");
    }
}
