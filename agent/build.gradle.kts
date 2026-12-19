import cn.gtemc.p2ponline.buildlogic.VanillaAdapterTask
import groovy.json.JsonSlurper

plugins {
    java
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

// Hide ASM from the game's class path, including when the agent rejects a modded launch.
val asmSources = configurations.create("asmSources")
dependencies {
    compileOnly(libs.log4j.api)
    compileOnly(project(path = ":game-api", configuration = "legacy1_7_10"))
    asmSources("org.ow2.asm:asm:9.9.1:sources@jar")
}
interface ArchiveTools {
    @get:Inject
    val archives: ArchiveOperations
}
val asmTree = run {
    val ops = objects.newInstance<ArchiveTools>().archives
    asmSources.elements.map { files -> files.map { ops.zipTree(it.asFile) } }
}
val prepareAsm = tasks.register<Sync>("prepareAsm") {
    inputs.file("build.gradle.kts")
    from(asmTree)
    include("org/objectweb/asm/*.java")
    includeEmptyDirs = false
    eachFile { path = path.replace("org/objectweb/asm/", "cn/gtemc/p2ponline/agent/asm/") }
    filteringCharset = "UTF-8"
    filter { line: String ->
        line.replace("org.objectweb.asm", "cn.gtemc.p2ponline.agent.asm")
            .replace("@Deprecated(forRemoval = false)", "@Deprecated")
    }
    into(layout.buildDirectory.dir("generated/agent"))
}
sourceSets.main { java.srcDir(prepareAsm) }
tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-proc:none", "-Xlint:-options"))
}

val dependenciesByName = mutableMapOf<String, Configuration>()
fun dependency(notation: String): Configuration = dependenciesByName.getOrPut(notation) {
    val config = configurations.create("input" + dependenciesByName.size) {
        isTransitive = false
        isCanBeConsumed = false
    }
    val module = notation.substringBefore('/')
    val item = if (module.startsWith(":")) {
        dependencies.project(mapOf("path" to module, "configuration" to notation.substringAfter('/')))
    } else if (module == "root") {
        dependencies.project(mapOf("path" to ":", "configuration" to notation.substringAfter('/')))
    } else notation
    dependencies.add(config.name, item)
    config
}

val root = rootProject.layout.projectDirectory
val core = dependency("root/agentCore")
val bundledNodes = dependency(":common/bundledNodes")
val game = sourceSets.create("game") {
    java.srcDir(root.dir("client/src/login/java"))
    val scope = compileOnlyConfigurationName
    dependencies {
        add(scope, sourceSets.main.get().output)
        add(scope, project(":client"))
        add(scope, "io.netty:netty-transport:4.1.97.Final@jar")
        add(scope, "io.netty:netty-common:4.1.97.Final@jar")
    }
}

// Give every physical source directory a single owner in the Gradle and IDEA models.
fun hooks(name: String, api: String, vararg shared: SourceSetOutput, screen: String? = null,
          release: Int = 8): SourceSetOutput {
    val variant = sourceSets.create(name) {
        val scope = compileOnlyConfigurationName
        dependencies {
            add(scope, sourceSets.main.get().output)
            add(scope, game.output)
            add(scope, project(":client"))
            add(scope, project(path = ":game-api", configuration = api))
            for (output in shared) add(scope, output)
            if (screen != null) {
                add(scope, project(path = screen.substringBefore('/'), configuration = screen.substringAfter('/')))
            }
        }
    }
    tasks.named<JavaCompile>(variant.compileJavaTaskName) {
        options.release.set(release)
    }
    return variant.output
}

val legacy7 = hooks("legacy7", "legacy1_7_10")
val legacy8 = hooks("legacy8", "legacy1_8")
val legacy = hooks("legacy", "legacy1_8", legacy8, screen = ":forge/forgeLegacy")
val legacy13 = hooks("legacy13", "mcp1_13_2", screen = ":forge/forge13")
val early = hooks("early", "intermediary1_14", screen = ":fabric/oldButtons")
val widgets = hooks("widgets", "intermediary1_16", screen = ":fabric/widgets")
val intermediary = hooks("intermediary", "intermediary1_16", widgets, screen = ":fabric/widgets")
val brand = hooks("brand", "intermediary1_16", widgets, intermediary)
val checked = hooks("checked", "intermediary1_18_2", widgets, intermediary, release = 17)
val named = hooks("named", "official26_1", screen = ":client:vanilla/official25", release = 25)

val versions = root.dir(".gradle/versions")
fun rows(file: String) = providers.fileContents(versions.file(file)).asText.get()
    .lineSequence().drop(1).filter { it.isNotBlank() }.map { it.trim().split(',') }
@Suppress("UNCHECKED_CAST")
val vanillaScreens = rootProject.extra["vanillaScreens"] as Map<String, String>
val forgeVersions = rows("targets.csv").filter { it[1] == "forge" }.associate { it[0] to it[2] }
tasks.jar {
    archiveFileName.set("p2ponline-agent-" + rootProject.version + ".jar")
    destinationDirectory.set(root.dir("target/client/agent"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
    manifest.attributes("Premain-Class" to "cn.gtemc.p2ponline.agent.Agent",
        "Implementation-Version" to rootProject.version.toString())
    from(root.file("LICENSE"))
    into("META-INF/p2ponline/common") {
        from(core, game.output, root.dir("client/src/main/resources"))
        from(root.dir("common/src/main/resources")) { exclude("p2ponline/nodes/**") }
        from(bundledNodes) { into("p2ponline/nodes") }
        exclude("assets/p2ponline/icon.png")
    }
}

// The same official libraries are valid regardless of the launcher's paths or file names.
fun libraries(mc: String, hash: String): String {
    val json = providers.fileContents(versions.file("metadata/$mc.json")).asText.get()
    val info = JsonSlurper().parseText(json) as Map<*, *>
    val client = (info["downloads"] as Map<*, *>)["client"] as Map<*, *>
    check(info["id"] == mc && client["sha1"] == hash)
    return (info["libraries"] as List<*>).flatMap { lib ->
        val downloads = (lib as Map<*, *>)["downloads"] as Map<*, *>
        val classifiers = downloads["classifiers"] as? Map<*, *>
        (listOfNotNull(downloads["artifact"]) + classifiers?.values.orEmpty()).map { (it as Map<*, *>)["sha1"] as String }
    }.distinct().sorted().joinToString(",")
}

fun cached(path: String, notation: String): Any {
    val local = root.file(".gradle/$path")
    return if (local.asFile.isFile) local else dependency(notation)
}

for ((mc, hash) in rows("clients.csv")) {
    val version = Runtime.Version.parse(mc)
    val minor = version.interim()
    val screen = vanillaScreens.getValue(mc)
    val namespace = when {
        version.feature() >= 26 -> "official"
        minor >= 14 -> "intermediary"
        minor == 13 -> "mcp"
        else -> "legacy"
    }
    val variants = when (namespace) {
        "official" -> listOf(named)
        "intermediary" -> listOf(if (minor >= 18) checked else brand, intermediary, if (minor >= 16) widgets else early)
        "mcp" -> listOf(legacy13)
        else -> listOf(legacy, if (minor == 7) legacy7 else legacy8)
    }
    val local = root.file(".gradle/mojang-objects/$hash/client.jar")
    val client = if (local.asFile.isFile) local else
        cached("qa/runtime/versions/$mc/$mc.jar", "mojang.objects:client:$hash@jar")
    val mappings = when (namespace) {
        "intermediary" -> cached("qa/fabric/libraries/net/fabricmc/intermediary/$mc/intermediary-$mc.jar",
            "net.fabricmc:intermediary:$mc@jar")
        "mcp" -> dependency("de.oceanlabs.mcp:mcp_config:$mc@zip")
        "legacy" -> {
            val id = mc + "-" + forgeVersions.getValue(mc)
            cached("qa/forge/libraries/net/minecraftforge/forge/$id/forge-$id.jar",
                "net.minecraftforge:forge:$id:universal@jar")
        }
        else -> null
    }
    val allowed = libraries(mc, hash)
    // Only the shared UI classes are loader-free. The agent supplies its own LegacyPlatform.
    val ui = if (screen.startsWith(":forge/")) dependency(screen).asFileTree.matching {
        include("**/adapter/HeadCanvas*.class", "**/adapter/PlayerSkin*.class", "**/adapter/NativeScreen*.class",
            "**/forge/LegacyGui*.class", "**/forge/LegacyWorlds*.class")
    } else dependency(screen)
    val prepare = tasks.register<VanillaAdapterTask>("vanilla" + mc.replace('.', '_')) {
        minecraft.set(mc)
        clientHash.set(hash)
        this.namespace.set(namespace)
        this.client.from(client)
        if (mappings != null) this.mappings.from(mappings)
        libraries.set(allowed)
        adapters.from(variants.map { it.classesDirs }, ui)
        output.set(layout.buildDirectory.dir("clients/$mc"))
    }
    tasks.jar {
        into("META-INF/p2ponline/$hash") {
            from(prepare)
            if (version >= Runtime.Version.parse("1.20.2")) {
                // GuestLog uses the presence of this resource to detect the address formatter.
                from(root.dir("client/vanilla/src/address/resources"))
            }
        }
    }
}
