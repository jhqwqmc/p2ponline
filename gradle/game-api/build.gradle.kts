import cn.gtemc.p2ponline.buildlogic.GameApiTask
import cn.gtemc.p2ponline.buildlogic.PackFormatTask

plugins {
    base
}

tasks.register("prepareIde") {
    group = "ide"
    description = "Generate the Minecraft API jars used by the adapter source sets"
    dependsOn(tasks.withType<GameApiTask>())
}

// IDEA imports every source set, including versions outside the selected build
if (providers.systemProperty("idea.sync.active").orNull == "true" && gradle.startParameter.taskNames.isEmpty()) {
    gradle.startParameter.setTaskNames(listOf(":game-api:prepareIde", ":agent:prepareAsm"))
}

data class ClientVersion(val hash: String, val mappings: String, val legacyPackFormat: String)

val versions = providers.fileContents(rootProject.layout.projectDirectory.file(".gradle/versions/clients.csv"))
    .asText.get().lineSequence().drop(1).filter { it.isNotBlank() }.associate {
        val (game, client, symbols, legacyPackFormat) = it.trim().split(',')
        game to ClientVersion(client, symbols, legacyPackFormat)
    }

fun artifact(name: String, coordinate: String): Provider<out FileCollection> {
    val api = configurations.dependencyScope("${name}Files")
    dependencies.add(api.name, coordinate) {
        isTransitive = false
    }
    return configurations.resolvable("${name}Input") {
        extendsFrom(api.get())
    }
}

// GameApiTask and PackFormatTask verify the SHA-1 of cached files
fun mojang(name: String, sha1: String, ext: String, mc: String? = null): Any {
    val root = rootProject.layout.projectDirectory
    val local = root.file(".gradle/mojang-objects/$sha1/client.$ext")
    if (local.asFile.isFile) return local
    if (mc != null) {
        val runtime = root.file(".gradle/qa/runtime/versions/$mc/$mc.jar")
        if (runtime.asFile.isFile) return runtime
    }
    return artifact(name, "mojang.objects:client:$sha1@$ext")
}

val clientJars = versions.mapValues { (mc, version) ->
    mojang("client" + mc.replace('.', '_'), version.hash, "jar", mc)
}

// Only loaders that package pack.mcmeta need the exact client's pack format
for ((mc, version) in versions) {
    val name = "packFormat" + mc.replace('.', '_')
    val extract = tasks.register<PackFormatTask>(name) {
        legacyFormat.set(version.legacyPackFormat)
        clientHash.set(version.hash)
        if (version.legacyPackFormat.isEmpty()) client.from(clientJars.getValue(mc))
        output.set(layout.buildDirectory.file("packFormats/$mc.txt"))
    }
    configurations.consumable(name) {
        outgoing.artifact(extract.flatMap { it.output }) { builtBy(extract) }
    }
}

fun game(namespace: String, mc: String, forge: String = "") {
    val name = namespace + mc.replace('.', '_')
    val version = versions.getValue(mc)
    val symbols = if (namespace == "srg" || namespace == "official") version.mappings else ""
    val officialNames = if (symbols.isEmpty()) null else mojang("${name}Official", symbols, "txt")
    val additional = when (namespace) {
        "intermediary" -> "net.fabricmc:intermediary:$mc:v2@jar"
        "srg", "mcp" -> "de.oceanlabs.mcp:mcp_config:$mc@zip"
        "legacy" -> "net.minecraftforge:forge:$mc-$forge:universal@jar"
        else -> null
    }?.let { artifact("${name}Mappings", it) }
    val generate = tasks.register<GameApiTask>("prepare${name.replaceFirstChar(Char::uppercase)}") {
        this.namespace.set(namespace)
        clientHash.set(version.hash)
        officialHash.set(symbols)
        client.from(clientJars.getValue(mc))
        if (officialNames != null) {
            official.from(officialNames)
        }
        if (additional != null) {
            mappings.from(additional)
        }
        output.set(layout.buildDirectory.file("api/$name.jar"))
    }
    configurations.consumable(name) {
        outgoing.artifact(generate.flatMap { it.output }) {
            builtBy(generate)
        }
    }
}

// One reference version per binary API
game("legacy", "1.7.10", "10.13.4.1614-1.7.10")
game("legacy", "1.8", "11.14.4.1577")
game("legacy", "1.11.2", "13.20.1.2588")
game("legacy", "1.12.2", "14.23.5.2864")
listOf("1.13.2", "1.14.2", "1.16.5").forEach {
    game("mcp", it)
}
listOf("1.14", "1.15", "1.16", "1.17", "1.18.2", "1.19", "1.19.3", "1.20.1", "1.20.2", "1.21.1", "1.21.6", "1.21.11")
    .forEach {
        game("intermediary", it)
    }
listOf("1.17.1", "1.18.2", "1.19.2", "1.19.4", "1.20.1", "1.20.4").forEach {
    game("srg", it)
}
listOf("1.20.4", "1.21.1", "1.21.6", "1.21.11", "26.1", "26.2", "26.3", "26.4").forEach {
    game("official", it)
}
