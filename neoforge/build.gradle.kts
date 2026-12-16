import cn.gtemc.p2ponline.buildlogic.Adapter

plugins {
    `java-library`
}

fun loaderClasspath(variant: String, vararg modules: String) {
    val entry = sourceSets.create(variant)
    val scope = configurations.named(entry.compileOnlyConfigurationName)
    configurations.consumable("${variant}Classpath") {
        extendsFrom(scope.get())
    }
    dependencies {
        for (module in modules) {
            add(scope.name, module) {
                isTransitive = false
                attributes {
                    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
                }
            }
        }
    }
    tasks.named<JavaCompile>(entry.compileJavaTaskName) {
        options.release.set(if (variant == "legacy") 17 else 21)
    }
}

// FML 1 published @Mod separately. FML 3 moved the metadata file
val legacyCore = "net.neoforged.fancymodloader:core:1.0.16"
val modernLoader = "net.neoforged.fancymodloader:loader:4.0.23"
loaderClasspath(
    "legacy",
    legacyCore,
    "net.neoforged.fancymodloader:language-java:1.0.16",
    "net.neoforged.fancymodloader:loader:1.0.16",
    "net.neoforged:mergetool:2.0.0",
)
loaderClasspath(
    "transition",
    "net.neoforged.fancymodloader:loader:3.0.18",
    "net.neoforged:mergetool:2.0.3",
)
// Use the Java 21 API shared by the Java 21 and Java 25 releases
loaderClasspath(
    "modern",
    modernLoader,
    "net.neoforged:mergetool:2.0.3",
)

fun Adapter.eventApi(legacy: Boolean) {
    val neoForge = if (legacy) "20.2.93" else "21.1.268"
    if (legacy) library("net.neoforged:neoforgespi:8.0.0")
    library("net.neoforged:neoforge:$neoForge:universal@jar")
        .library("net.neoforged:bus:7.2.0")
}

for (level in listOf(17, 21, 25)) {
    val legacy = level == 17
    val generation = if (legacy) "legacy" else "modern"
    Adapter(project, "neo$level", level, "official", "1.20.4", "events", "events/$generation", "settings/$generation")
        .uses(":client:vanilla", "official17")
        .eventApi(legacy)
    configurations.named("neo${level}CompileOnly") {
        extendsFrom(configurations.getByName("${generation}CompileOnly"))
    }
}

// FML 3 spans both tick APIs. Compile the old one separately at Java 21 so
// Gradle never has to resolve two versions of NeoForge on one classpath
Adapter(project, "neo205", 21, "official", "1.20.4", "events/legacy")
    .library("net.neoforged:mergetool:2.0.0")
    .eventApi(legacy = true)
val neo21 = tasks.named<JavaCompile>("compileNeo21Java")
configurations.named("neo205") {
    outgoing.artifact(neo21.flatMap { it.destinationDirectory }) {
        builtBy(neo21)
    }
}

dependencies {
    add("legacyImplementation", sourceSets["neo17"].output)
    add("transitionImplementation", sourceSets["neo205"].output)
    add("transitionImplementation", sourceSets["neo21"].output)
    add("modernImplementation", sourceSets["neo21"].output)
}
