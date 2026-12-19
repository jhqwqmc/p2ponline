import cn.gtemc.p2ponline.buildlogic.CheckBytecode
import cn.gtemc.p2ponline.buildlogic.LanguageResources
import cn.gtemc.p2ponline.buildlogic.WebSocketSource
import groovy.json.JsonSlurper
import java.io.Serializable
import java.util.Properties
import java.util.jar.JarFile

plugins {
    `java-base`
}

group = "cn.gtemc"
version = providers.gradleProperty("modVersion").get()
java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

data class Target(
    val mc: String,
    val loader: String,
    val loaderVersion: String,
    val release: Int
) : Serializable {
    private val parts = mc.split('.').map(String::toInt)
    private val minor = parts[1]
    private val patch = parts.getOrElse(2) { 0 }
    private val major = loaderVersion.substringBefore('.').toInt()

    val id = "${loader}_${mc.replace('.', '_')}"

    fun jarName(version: String) = "p2ponline-$loader-$version-mc$mc.jar"

    // The build uses a newer Fabric Loader than most modpacks need
    val fabricMinimum = if (loader == "fabric") when (release) {
        8, 16 -> "0.14.9"
        17 -> if (minor == 18 || minor == 19 && patch < 3) "0.14.9" else "0.14.21"
        21 -> "0.15.10"
        25 -> "0.18.6"
        else -> error("Review Fabric Loader compatibility for Java $release")
    } else null

    // NeoForge 1.20.1 still used Forge's loader and descriptor
    val module = if (loader == "neoforge" && mc == "1.20.1") "forge" else loader
    val old = module == "forge" && major < 25
    val languageFormat = when {
        module == "fabric" -> "fabric"
        // Forge switched from en_US to en_us in Minecraft 1.11
        old && minor < 11 -> "forgeLegacy"
        old -> "forge"
        module == "neoforge" && (parts[0] >= 26 || minor > 20 || minor == 20 && patch >= 6) -> "neoforge"
        else -> null
    }

    // 1.20.2 introduced Connection.getLoggableAddress(boolean)
    val addressMixin = parts[0] >= 26 || minor > 20 || minor == 20 && patch >= 2

    // Older clients can switch protocols while Netty is still activating the channel
    val loginMixin = !addressMixin && (module == "fabric" || module == "forge" && mc == "1.20.1")
    val loginAccess = when {
        module != "forge" || parts[0] != 1 -> ""
        minor == 12 -> "login12"
        minor == 13 -> "login13"
        minor == 14 && patch < 4 -> "login14"
        else -> ""
    }
    val variant = when (module) {
        "fabric" -> "main"
        "forge" -> when {
            mc == "1.7.10" -> "forgeCpw"
            old && minor == 8 -> "forgeLegacy"
            old -> "forgeLegacy9"
            major >= 56 -> "forgeContext"
            else -> "forgeModern"
        }

        "neoforge" -> when {
            release == 17 -> "legacy"
            mc.startsWith("1.20.") -> "transition"
            else -> "modern"
        }

        else -> error("Unknown loader $loader")
    }
    val descriptor = when {
        module == "fabric" -> "fabric.mod.json"
        old -> "mcmod.info"
        variant == "legacy" || module == "forge" -> "META-INF/mods.toml"
        else -> "META-INF/neoforge.mods.toml"
    }
    val needsPack = descriptor == "mcmod.info" || descriptor == "META-INF/mods.toml"
    val resources = when {
        old -> "oldGui"
        variant == "forgeContext" -> "forgeModern"
        else -> variant
    }
    val icon = if (descriptor == "META-INF/mods.toml") "p2ponline.png" else "assets/p2ponline/icon.png"

    // Older ModInfo reads logoFile from the TOML header (MinecraftForge#5775)
    val needsHeaderLogo = module == "forge" && major in 25..26

    val entry = when (module) {
        "fabric" -> "adapter/mixin/ScreenMixin"
        "forge" -> "forge/P2POnlineForge"
        else -> "neoforge/P2POnlineNeoForge"
    }

    val hook = when {
        old && minor == 12 -> ":forge/forgeLegacy12"
        old -> ":forge/$variant"
        module == "fabric" -> ":fabric/" + when {
            release == 25 -> "named"
            minor == 14 -> "oldButtons"
            minor == 15 -> "oldButtons15"
            minor == 16 -> "widgets"
            minor <= 18 -> "matrix$release"
            minor == 19 && patch < 3 -> "text"
            minor == 19 -> "builder"
            minor == 20 && patch < 2 -> "draw"
            minor == 21 && patch >= 9 -> "keyInput21"
            minor == 21 && patch >= 6 -> "layered21"
            else -> "plain$release"
        }

        release == 8 -> ":forge/" + when (minor) {
            13 -> "forge13"
            14 -> if (patch < 4) "forge14" else "forge144"
            15 -> "forge144"
            else -> "forge16"
        }

        else -> ":$module/" + when {
            variant == "transition" -> "neo205"
            module == "neoforge" -> "neo$release"
            minor == 17 && release == 16 -> "forge117"
            minor == 18 && release == 17 -> "forge118"
            release == 17 -> "forge119"
            release == 21 && (minor < 21 || patch < 6) -> "forge121"
            else -> "bus7$release"
        }
    }
    val screen = when {
        release == 8 || module == "fabric" && release < 25 -> null
        release == 25 && minor >= 4 -> "gui254"
        release == 25 && minor >= 3 -> "gui253"
        release == 25 && minor >= 2 -> "gui25"
        release == 21 && minor == 21 && patch >= 9 -> "keyInput21"
        release == 21 && minor == 21 && patch >= 6 -> "layered21"
        module != "forge" || release >= 21 -> "official$release"
        minor <= 18 -> "srg$release"
        minor == 19 && patch < 3 -> "srg19"
        minor == 19 -> "srg193"
        minor == 20 && patch < 2 -> "srg20"
        else -> "srg202"
    }?.let { ":client:vanilla/$it" }
}

val matrix = providers.fileContents(layout.projectDirectory.file(".gradle/versions/targets.csv"))
    .asText.get().lineSequence().drop(1).filter(String::isNotBlank).map {
        val (game, kind, loader, java) = it.trim().split(',')
        Target(game, kind, loader, java.toInt())
    }.toList()

// Reuse the same screen variants when building the loader-free client.
extra.set("vanillaScreens", matrix.filter { it.old || it.mc == "1.13.2" || it.module == "fabric" }
    .associate { it.mc to (it.screen ?: it.hook) })

fun selection(key: String) = providers.gradleProperty(key).orNull?.split(',')?.map(String::trim)
val games = selection("mc")
val loaders = selection("loader")
val targets = matrix.filter { games?.contains(it.mc) != false && loaders?.contains(it.loader) != false }
require(targets.isNotEmpty() && targets.distinctBy { it.id }.size == targets.size) {
    "Empty or duplicate target selection. See .gradle/versions/targets.csv."
}

// Compile bundled dependencies at the game's Java level and relocate their packages
val librarySources = configurations.dependencyScope("librarySources")
val archives = configurations.resolvable("sourceArchives") {
    extendsFrom(librarySources.get())
}
dependencies {
    listOf(libs.eddsa, libs.websocket, libs.toml).forEach { lib ->
        add(librarySources.name, "${lib.get().module}:${lib.get().version}:sources@jar")
    }
}

interface ArchiveTools {
    @get:Inject
    val archives: ArchiveOperations
}

val sourceTrees = run {
    val ops = objects.newInstance<ArchiveTools>().archives
    archives.flatMap { it.elements }.map { files ->
        files.map { ops.zipTree(it.asFile) }
    }
}
val prepareSources = tasks.register<Sync>("prepareSources") {
    from(sourceTrees) {
        exclude("**/SNIHelper.java")
        filesMatching("**/ws/client/Misc.java") {
            filter(WebSocketSource::class.java)
        }
        filesMatching("**/ws/client/ReadingThread.java") {
            filter(WebSocketSource.ReadingThread::class.java)
        }
    }
    from("common/src/main/java", "common/src/bundled/java", "client/src/main/java")
    into(layout.buildDirectory.dir("generated/modSources"))
    include("**/*.java")
    filteringCharset = "UTF-8"
    filter { line: String ->
        line.replace("net.i2p.crypto.eddsa", "cn.gtemc.p2ponline.internal.eddsa")
            .replace("com.neovisionaries.ws.client", "cn.gtemc.p2ponline.internal.websocket")
            .replace("com.github.jezza", "cn.gtemc.p2ponline.internal.toml")
            // The upstream optional certificate conversion uses a private Sun class
            .replace("import sun.security.x509.X509Key;", "")
            .replace("publicKey instanceof X509Key", "\"X.509\".equalsIgnoreCase(publicKey.getFormat())")
    }
}

fun compileFor(name: String, level: Int, sources: Any, dependencies: FileCollection) =
    tasks.register<JavaCompile>("compile${name}Java$level") {
        javaCompiler.set(javaToolchains.compilerFor {
            languageVersion.set(JavaLanguageVersion.of(25))
        })
        source(sources)
        classpath = dependencies
        sourceCompatibility = level.toString()
        targetCompatibility = level.toString()
        options.release.set(level)
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-proc:none", "-Xlint:-options,-dep-ann,-removal"))
        destinationDirectory.set(layout.buildDirectory.dir("classes/$name/$level"))
    }

// Minecraft supplies the logger at runtime
val gameLoggingApi = configurations.dependencyScope("gameLoggingApi")
dependencies.add(gameLoggingApi.name, libs.log4j.api)
val gameLogging = configurations.resolvable("gameLogging") {
    extendsFrom(gameLoggingApi.get())
}
val bases = (targets.map { it.release } + 8).distinct().associateWith {
    compileFor("Core", it, prepareSources, gameLogging.get())
}
configurations.consumable("agentCore") {
    val core = bases.getValue(8)
    outgoing.artifact(core.flatMap { it.destinationDirectory }) { builtBy(core) }
}

fun projectFiles(ref: String): Provider<out FileCollection> {
    val (module, variant) = ref.split('/')
    val key = module.replace(":", "_") + variant
    val scope = configurations.dependencyScope("${key}Scope")
    dependencies.add(scope.name, dependencies.project(mapOf("path" to module, "configuration" to variant)))
    return configurations.resolvable("${key}Classes") {
        extendsFrom(scope.get())
    }
}

val bindings = targets.flatMap { listOfNotNull(it.hook, it.screen) }.distinct().associateWith(::projectFiles)
val bundledNodes = projectFiles(":common/bundledNodes")
val withEntry = targets.filter { !it.old && it.module != "fabric" }
val api =
    withEntry.distinctBy { it.variant }.associate { it.variant to projectFiles(":${it.module}/${it.variant}Classpath") }
val entries = withEntry.distinctBy { it.variant to it.release }.associate { target ->
    val key = target.variant to target.release
    key to compileFor(
        target.variant.replaceFirstChar(Char::uppercase), target.release,
        files("${target.module}/src/${target.variant}/java"),
        files(bindings.getValue(target.hook), api.getValue(target.variant))
    )
}

val addressConfig = "p2ponline.address.mixins.json"
val loginConfig = "p2ponline.login.mixins.json"
val modHomepage = providers.gradleProperty("modHomepage").get()
val translations = layout.projectDirectory.dir("client/src/main/resources/p2ponline")
val modDescription = providers.fileContents(translations.file("lang/en_us.properties")).asText.map {
    Properties().apply {
        load(it.reader())
    }.getProperty("mod.description")
}.get()
val generateLanguages = tasks.register<LanguageResources>("generateLanguages") {
    sourceDirectory.set(translations)
    outputDirectory.set(layout.buildDirectory.dir("generated/languages"))
}

val packFormats = targets.filter { it.needsPack }.map { it.mc }.distinct().associateWith { mc ->
    projectFiles(":game-api/packFormat" + mc.replace('.', '_')).flatMap { it.elements }
        .map { it.single().asFile.readText().toInt() }
}

val artifacts = targets.associateWith { target ->
    val props = mapOf(
        "minecraft" to target.mc,
        "version" to version.toString(),
        "java" to target.release.toString(),
        "modHomepage" to modHomepage,
        "modDescription" to modDescription,
        "loaderMajor" to target.loaderVersion.substringBefore('.'),
        "fabricMinimum" to target.fabricMinimum.orEmpty(),
        "addressConfig" to addressConfig,
        "fabricVersionMixin" to if (target.addressMixin) addressConfig else loginConfig
    )
    val packFormat = if (target.needsPack) packFormats.getValue(target.mc) else null
    tasks.register<Jar>("jar_${target.id}") {
        group = "minecraft"
        archiveFileName.set(target.jarName(version.toString()))
        destinationDirectory.set(layout.projectDirectory.dir("target/client/${target.loader}"))
        duplicatesStrategy = DuplicatesStrategy.FAIL
        from(bases.getValue(target.release).flatMap { it.destinationDirectory })
        from(bindings.getValue(target.hook))
        target.screen?.let { screen ->
            from(bindings.getValue(screen))
        }
        entries[target.variant to target.release]?.let { entry ->
            from(entry.flatMap { it.destinationDirectory })
        }
        from("common/src/main/resources") { exclude("p2ponline/nodes/**") }
        from(bundledNodes) { into("p2ponline/nodes") }
        from("client/src/main/resources") {
            // Some GuiModList versions only accept a filename at the root of the JAR
            filesMatching("assets/p2ponline/icon.png") {
                path = target.icon
            }
        }
        target.languageFormat?.let { format ->
            from(generateLanguages.flatMap { it.outputDirectory.dir(format) })
        }
        from("LICENSE")
        // Forge 1.20 and 1.20.1 share a screen source set, but only 1.20.1 needs this hook
        if (!target.loginMixin && target.loginAccess.isEmpty()) {
            exclude("cn/gtemc/p2ponline/adapter/login/**", "cn/gtemc/p2ponline/client/LoginRead.class")
        }
        if (target.loginAccess.isNotEmpty()) {
            from("forge/src/${target.loginAccess}/resources")
            if (target.old) {
                manifest.attributes("FMLAT" to "accesstransformer.cfg")
            }
        }
        if (target.loginMixin) {
            from("client/src/login/resources")
            if (target.module == "forge") {
                manifest.attributes("MixinConfigs" to loginConfig)
            }
        }
        if (target.addressMixin) {
            from("client/vanilla/src/address/resources")
            // The earliest NeoForge 20.2 betas still scan the manifest
            if (target.module == "forge" || target.module == "neoforge" && target.mc == "1.20.2")
                manifest.attributes("MixinConfigs" to addressConfig)
        }
        from("${target.module}/src/${target.resources}/resources") {
            filteringCharset = "UTF-8"
            filesMatching(listOf(target.descriptor, "p2ponline.fabric.mixins.json", "version.properties")) {
                expand(props)
            }
            if (packFormat != null) {
                filesMatching("pack.mcmeta") {
                    val format = packFormat.get().toString()
                    filter { line: String -> line.replace("\"\${packFormat}\"", format) }
                }
            }
            if (target.needsHeaderLogo) {
                filesMatching(target.descriptor) {
                    filter { line: String ->
                        if (line.trim() == "[[mods]]") "logoFile = \"${target.icon}\"\n\n$line" else line
                    }
                }
            }
        }
        inputs.properties(props)
        if (packFormat != null) inputs.property("packFormat", packFormat)
        inputs.property("needsHeaderLogo", target.needsHeaderLogo)
        inputs.property("iconPath", target.icon)
        manifest.attributes(
            mapOf(
                "Implementation-Version" to props.getValue("version"),
                "P2P-Minecraft" to target.mc, "P2P-Loader" to target.loader,
                "P2P-Java" to target.release.toString()
            )
        )
    }
}

@CacheableTask
abstract class VerifyMods : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jars: ConfigurableFileCollection

    @get:Input
    abstract val expected: MapProperty<String, Target>

    @get:Input
    abstract val expectedPackFormats: MapProperty<String, Int>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val targets = expected.get()
        val files = jars.files.sortedBy { it.name }
        check(files.map { it.name } == targets.keys.sorted()) {
            "Built JARs do not match the selected targets"
        }

        val rows = mutableListOf("file,java,classMajor,classes,loaderDescriptor,loader,loaderRange,platformRange")
        for (file in files) {
            val target = targets.getValue(file.name)
            val major = 44 + target.release
            JarFile(file).use { jar ->
                val metadata = jar.getInputStream(jar.required(target.descriptor)).bufferedReader().use { it.readText() }
                check(target.mc in metadata && "p2ponline" in metadata && "\${" !in metadata) {
                    "Invalid metadata in $file"
                }
                jar.checkResources(target, metadata)
                jar.checkAdapters(target, metadata)
                val loader = jar.checkLoader(target, metadata)
                val count = jar.checkClasses(file.name, major)
                rows.add("${file.name},${target.release},$major,$count,${target.descriptor}," +
                        "${loader.name},\"${loader.range}\",\"${loader.platformRange}\"")
            }
        }
        report.get().asFile.writeText(rows.joinToString("\n", postfix = "\n"))
        logger.lifecycle("Verified ${files.size} mod JARs")
    }

    private fun JarFile.required(path: String) = requireNotNull(getJarEntry(path)) {
        "$name lacks $path"
    }

    private fun JarFile.checkResources(target: Target, metadata: String) {
        required("LICENSE")
        required(target.icon)
        check("MIT" in metadata && target.icon in metadata) {
            "Incomplete license or mod icon in $name"
        }
        if (target.needsHeaderLogo) {
            val header = metadata.substringBefore("[[mods]]")
            check(property(header, "logoFile") == target.icon) {
                "Missing top-level logoFile in $name"
            }
        }
        for (path in listOf(
            "lang/en_us.properties", "lang/zh_cn.properties", "regions.properties",
            "nodes/nodes.json"
        )) {
            required("p2ponline/$path")
        }

        if (!target.needsPack) return
        val format = expectedPackFormats.get().getValue(target.mc)
        val json = getInputStream(required("pack.mcmeta")).use { JsonSlurper().parse(it) as Map<*, *> }
        val pack = json["pack"] as Map<*, *>
        check(pack["pack_format"] == format &&
                listOf("min_format", "max_format").all { it !in pack || pack[it] == format }) {
            "Invalid pack format in $name for Minecraft ${target.mc}"
        }
    }

    private fun JarFile.checkAdapters(target: Target, metadata: String) {
        val prefix = "cn/gtemc/p2ponline/"
        val requiredClasses = listOf(
            target.entry, "client/MenuController", "client/MenuView", "client/RoomPanel",
            "client/WorldRooms", "client/GuestLog", "client/ClientSettings",
            "net/Room", "net/RoomCode", "net/LanGame", "net/RelayChoice", "net/PlayerName",
            "net/EasyTierWire", "net/EasyTierRpc", "net/EasyTierRelay", "net/EasyTierDirectory", "net/Stun",
            "net/NodeSnapshot", "net/BackgroundChecks", "net/NodeDirectory"
        )
        for (type in requiredClasses) {
            required("$prefix$type.class")
        }
        required(prefix + if (target.old) "forge/LegacyGui.class" else "adapter/NativeScreen.class")
        if (!target.old && target.module != "fabric") {
            required(prefix + "adapter/ClientHook.class")
        }

        val address = "p2ponline.address.mixins.json"
        val login = "p2ponline.login.mixins.json"
        val access = target.loginAccess.isNotEmpty()
        val attributes = manifest.mainAttributes
        check((getEntry(address) != null) == target.addressMixin &&
                (getEntry(prefix + "adapter/address/ConnectionMixin.class") != null) == target.addressMixin &&
                (address in metadata) == (target.addressMixin && target.module != "forge")) {
            "Incorrect address adapter in $name"
        }
        check((getEntry(login) != null) == target.loginMixin &&
                (getEntry(prefix + "adapter/login/LoginMixin.class") != null) == target.loginMixin &&
                (login in metadata) == (target.loginMixin && target.module == "fabric")) {
            "Invalid login mixin in $name"
        }
        val expectedManifest = when {
            target.addressMixin && target.module == "forge" -> address
            target.addressMixin && target.module == "neoforge" && target.mc == "1.20.2" -> address
            target.loginMixin && target.module == "forge" -> login
            else -> null
        }
        check(attributes.getValue("MixinConfigs") == expectedManifest) {
            "Invalid mixin manifest in $name"
        }
        val transformer = if (access && target.old) "accesstransformer.cfg" else null
        check((getEntry("META-INF/accesstransformer.cfg") != null) == access &&
                (getEntry(prefix + "adapter/ForgeLogin.class") != null) == access &&
                (getEntry(prefix + "client/LoginRead.class") != null) == (access || target.loginMixin) &&
                attributes.getValue("FMLAT") == transformer) {
            "Incorrect login adapter in $name"
        }
    }

    private data class LoaderInfo(val name: String, val range: String = "", val platformRange: String = "")

    private fun property(section: String, key: String) = section.lineSequence()
        .first { it.substringBefore('=').trim() == key }
        .substringAfter('=').trim().removeSurrounding("\"")

    private fun JarFile.checkLoader(target: Target, metadata: String): LoaderInfo {
        if (target.old) return LoaderInfo("fml")
        if (target.module == "fabric") {
            val descriptor = JsonSlurper().parseText(metadata) as Map<*, *>
            val mixins = buildList {
                add("p2ponline.fabric.mixins.json")
                if (target.addressMixin) {
                    add("p2ponline.address.mixins.json")
                }
                if (target.loginMixin) {
                    add("p2ponline.login.mixins.json")
                }
            }
            check(descriptor["mixins"] == mixins && mixins.all { getEntry(it) != null }) {
                "Invalid Fabric mixins in $name"
            }
            val depends = descriptor["depends"] as Map<*, *>
            val range = ">=${requireNotNull(target.fabricMinimum)}"
            check(depends["minecraft"] == target.mc && depends["fabricloader"] == range) {
                "Unexpected Fabric Loader dependency in $name"
            }
            return LoaderInfo("fabricloader", range)
        }

        val platform = metadata.split("[[dependencies.p2ponline]]").drop(1)
            .single { property(it, "modId") in setOf("neoforge", "forge") }
        return LoaderInfo(
            property(metadata, "modLoader"),
            property(metadata, "loaderVersion"),
            property(platform, "versionRange")
        )
    }

    private fun JarFile.checkClasses(file: String, major: Int): Int {
        val excluded = setOf("html", "js", "css", "dll", "so", "dylib", "exe", "jar")
        var count = 0
        for (entry in entries()) {
            val path = entry.name
            check(!path.startsWith("web/") && path.substringAfterLast('.').lowercase() !in excluded) {
                "Unexpected bundled resource in $file: $path"
            }
            if (!path.endsWith(".class")) continue
            check(path.startsWith("cn/gtemc/p2ponline/")) {
                "Unexpected class namespace in $file: $path"
            }
            getInputStream(entry).use {
                CheckBytecode.verify(it.readBytes(), major, "$file!$path")
            }
            count++
        }
        return count
    }
}

val verifyMods = tasks.register<VerifyMods>("verifyMods") {
    group = "verification"
    jars.from(artifacts.values)
    expected.set(targets.associateBy { it.jarName(version.toString()) })
    packFormats.forEach { (mc, format) -> expectedPackFormats.put(mc, format) }
    report.set(layout.buildDirectory.file("reports/targets.csv"))
}

tasks.register("listTargets") {
    group = "minecraft"
    val lines = targets.map { target ->
        val minimum = target.fabricMinimum?.let { "  Fabric Loader >=$it" }.orEmpty()
        "${target.mc}  ${target.loader} ${target.loaderVersion}  Java ${target.release}$minimum"
    }
    doLast {
        lines.forEach(::println)
    }
}
tasks.check {
    dependsOn(verifyMods)
}
tasks.assemble {
    dependsOn(artifacts.values)
    if (games == null && loaders == null) dependsOn(":agent:jar")
}
tasks.register("buildAll") {
    group = "build"
    description = "Compile, package and check every selected Minecraft / loader combination."
    dependsOn(tasks.build)
}

file("qa/local.gradle.kts").takeIf { it.isFile }?.let {
    apply(from = it)
}
