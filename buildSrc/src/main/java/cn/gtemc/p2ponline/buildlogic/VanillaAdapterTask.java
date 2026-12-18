package cn.gtemc.p2ponline.buildlogic;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;

@CacheableTask
public abstract class VanillaAdapterTask extends DefaultTask {
    @Input public abstract Property<String> getMinecraft();
    @Input public abstract Property<String> getNamespace();
    @Input public abstract Property<String> getClientHash();
    @Input public abstract Property<String> getLibraries();

    @InputFiles @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getClient();

    @InputFiles @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getMappings();

    @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getAdapters();

    @OutputDirectory public abstract DirectoryProperty getOutput();
    @Inject protected abstract FileSystemOperations getFiles();

    @TaskAction
    public void generate() throws IOException {
        var client = GameApiTask.verified(getClient(), getClientHash().get());
        var mappings = getMappings().isEmpty() ? null : getMappings().getSingleFile().toPath();
        var inputs = new ArrayList<byte[]>();
        for (var file : getAdapters().getAsFileTree().matching(pattern -> {
            pattern.include("**/*.class");
            pattern.exclude("**/mixin/**", "**/*Mixin.class", "**/ModMenuIntegration*.class", "**/LoginRead.class");
        })) {
            inputs.add(Files.readAllBytes(file.toPath()));
        }
        var remapper = new VanillaRemapper(getNamespace().get(), mappings, client, inputs);
        var hooks = VanillaNames.hooks(getMinecraft().get(), remapper);
        var metadata = new StringBuilder();
        hooks.forEach((key, value) -> metadata.append(key).append('=').append(value).append('\n'));
        metadata.append("libraries=").append(getLibraries().get()).append('\n');

        var output = getOutput().get().getAsFile().toPath();
        getFiles().delete(spec -> spec.delete(output));
        Files.createDirectories(output);
        Files.writeString(output.resolve("hooks.properties"), metadata);
        for (byte[] bytes : inputs) {
            String name = new ClassReader(bytes).getClassName();
            var target = output.resolve(name + ".class");
            Files.createDirectories(target.getParent());
            Files.write(target, remapper.remap(bytes));
        }
    }
}
