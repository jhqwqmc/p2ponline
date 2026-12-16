package cn.gtemc.p2ponline.buildlogic;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ExternalModuleDependency;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaToolchainService;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class Adapter {
    private final Project project;
    private final SourceSet sources;
    private final Configuration compileOnly;

    public Adapter(Project project, String name, int release, String namespace, String game, String... folders) {
        this.project = project;
        var configurations = project.getConfigurations();
        var sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
        sources = sourceSets.create(name);
        sources.getJava().setSrcDirs(Arrays.stream(folders)
                .map(folder -> "src/" + folder + "/java")
                .toList());

        compileOnly = configurations.getByName(sources.getCompileOnlyConfigurationName());
        uses(":client", "apiElements");
        uses(":game-api", namespace + game.replace(".", "_"));
        if (!namespace.equals("legacy")) {
            library("com.mojang:brigadier:1.3.10");
        }

        var tools = project.getExtensions().getByType(JavaToolchainService.class);
        var compiler = tools.compilerFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.of(25)));
        var compile = project.getTasks().named(sources.getCompileJavaTaskName(), JavaCompile.class, task -> {
            task.getJavaCompiler().set(compiler);
            task.getOptions().getRelease().set(release);
            task.getOptions().setEncoding("UTF-8");
            task.getOptions().getCompilerArgs().addAll(List.of("-proc:none", "-Xlint:-options"));
        });

        configurations.consumable(name, configuration -> {
            var classes = compile.flatMap(JavaCompile::getDestinationDirectory);
            configuration.getOutgoing().artifact(classes, artifact -> artifact.builtBy(compile));
        });
        project.getTasks().named("assemble").configure(task -> task.dependsOn(compile));
    }

    public Adapter loginRead() {
        sources.getJava().srcDir(project.getRootProject().file("client/src/login/java"));
        // Older clients expose the login channel through Minecraft's copy of Netty
        return library("io.netty:netty-common:4.1.97.Final@jar")
                .library("io.netty:netty-transport:4.1.97.Final@jar");
    }

    public Adapter loginMixin() {
        sources.getJava().srcDir("src/login/java");
        return loginRead();
    }

    public Adapter uses(String path, String name) {
        var dependency = project.getDependencies().project(Map.of("path", path, "configuration", name));
        compileOnly.getDependencies().add(dependency);
        return this;
    }

    public Adapter library(String notation) {
        var dependency = (ExternalModuleDependency) project.getDependencies().create(notation);
        dependency.setTransitive(false);
        compileOnly.getDependencies().add(dependency);
        return this;
    }
}
