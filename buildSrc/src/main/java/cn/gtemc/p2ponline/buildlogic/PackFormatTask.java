package cn.gtemc.p2ponline.buildlogic;

import groovy.json.JsonSlurper;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.zip.ZipFile;

@CacheableTask
public abstract class PackFormatTask extends DefaultTask {
    @Input public abstract Property<String> getLegacyFormat();
    @Input public abstract Property<String> getClientHash();

    @InputFiles @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getClient();

    @OutputFile public abstract RegularFileProperty getOutput();

    @TaskAction
    public void extract() throws IOException {
        String legacy = getLegacyFormat().get();
        int format = legacy.isEmpty() ? clientFormat() : Integer.parseInt(legacy);
        Files.writeString(getOutput().get().getAsFile().toPath(), Integer.toString(format));
    }

    private int clientFormat() throws IOException {
        var path = GameApiTask.verified(getClient(), getClientHash().get());
        try (var jar = new ZipFile(path.toFile())) {
            var entry = jar.getEntry("version.json");
            if (entry == null) throw new IOException("Missing version.json in " + path);
            try (var stream = jar.getInputStream(entry)) {
                var version = (Map<?, ?>) new JsonSlurper().parse(stream);
                // Older clients store a single integer. Later formats distinguish resources from data packs.
                Object format = version.get("pack_version");
                if (format instanceof Map<?, ?> pack) {
                    format = pack.containsKey("resource_major") ? pack.get("resource_major") : pack.get("resource");
                }
                if (format instanceof Integer major && major > 0) return major;
                throw new IOException("Invalid resource pack version in " + path);
            }
        }
    }
}
