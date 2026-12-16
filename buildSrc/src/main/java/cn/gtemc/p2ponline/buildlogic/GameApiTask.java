package cn.gtemc.p2ponline.buildlogic;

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
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@CacheableTask
public abstract class GameApiTask extends DefaultTask {
    @Input
    public abstract Property<String> getNamespace();

    @Input
    public abstract Property<String> getClientHash();

    @Input
    public abstract Property<String> getOfficialHash();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getClient();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getOfficial();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getMappings();

    @OutputFile
    public abstract RegularFileProperty getOutput();

    @TaskAction
    public void prepare() throws IOException {
        Path output = getOutput().get().getAsFile().toPath();
        Path client = verified(getClient(), getClientHash().get());
        Path official = verified(getOfficial(), getOfficialHash().get());
        Path mappings = getMappings().isEmpty() ? null : getMappings().getSingleFile().toPath();

        boolean unmapped = official == null && mappings == null;
        if (unmapped && sameContents(client, output)) {
            return;
        }

        // IDEA may refresh the classpath while another build is compiling against it
        Path staged = Files.createTempFile(output.getParent(), output.getFileName().toString(), ".tmp");
        try {
            if (unmapped) {
                Files.copy(client, staged, StandardCopyOption.REPLACE_EXISTING);
            } else {
                GameApi.generate(getNamespace().get(), client, mappings, official, staged);
                if (sameContents(staged, output)) {
                    return;
                }
            }

            try {
                Files.move(staged, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(staged, output, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static boolean sameContents(Path source, Path output) throws IOException {
        return Files.isRegularFile(output) && Files.mismatch(source, output) == -1;
    }

    private static Path verified(ConfigurableFileCollection inputs, String expected) throws IOException {
        if (expected.isEmpty()) {
            return null;
        }

        Path file = inputs.getSingleFile().toPath();
        try (var stream = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-1"))) {
            stream.transferTo(OutputStream.nullOutputStream());
            String actual = HexFormat.of().formatHex(stream.getMessageDigest().digest());
            if (!actual.equals(expected)) {
                throw new IOException("Minecraft asset checksum mismatch for " + file);
            }
            return file;
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
