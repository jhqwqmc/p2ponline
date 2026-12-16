import cn.gtemc.p2ponline.buildlogic.Adapter

plugins {
    `java-library`
}

fun forgeApi(variant: String, hook: String, release: Int, vararg libraries: String) {
    val entry = sourceSets.create(variant)
    val scope = configurations.named(entry.compileOnlyConfigurationName)
    configurations.consumable("${variant}Classpath") {
        extendsFrom(scope.get())
    }
    dependencies {
        add(entry.implementationConfigurationName, sourceSets[hook].output)
        for (library in libraries) {
            add(scope.name, "net.minecraftforge:$library") {
                isTransitive = false
            }
        }
    }
    tasks.named<JavaCompile>(entry.compileJavaTaskName) {
        options.release.set(release)
    }
}

// GuiScreen uses LWJGL 2 mouse events. The GL11 calls for skin layers also exist in LWJGL 3
val lwjgl2 = "org.lwjgl.lwjgl:lwjgl:2.9.3@jar"
val legacyGui = arrayOf("oldGui", "heads", "heads/network")
Adapter(project, "forgeCpw", 8, "legacy", "1.7.10", "forgeCpw", "oldGui", "heads").library(lwjgl2)
Adapter(project, "forgeLegacy", 8, "legacy", "1.8", "forgeLegacy", *legacyGui, "legacyFactory").library(lwjgl2)
Adapter(project, "forgeLegacy9", 8, "legacy", "1.11.2", "forgeLegacy9", *legacyGui, "legacyFactory").library(lwjgl2)
Adapter(project, "forgeLegacy12", 8, "legacy", "1.12.2", "forgeLegacy9", "forgeLegacy12", *legacyGui, "login", "login12")
    .library(lwjgl2).loginRead()

fun forge(name: String, mc: String, fml: String, bus: String, spi: String, screen: String, ticks: String) {
    val api = if (name == "forge144") "1.14.2" else mc
    val login = when (name) {
        "forge13" -> arrayOf("login", "login13")
        "forge14" -> arrayOf("login", "login14")
        else -> emptyArray()
    }
    val skins = if (name == "forge13") "heads/network" else "heads/play"
    Adapter(project, name, 8, "mcp", api, screen, "$ticks/tick", "heads", skins, *login)
        .library(lwjgl2)
        .library("net.minecraftforge:forge:$mc-$fml:universal@jar")
        .library("net.minecraftforge:eventbus:$bus")
        .library("net.minecraftforge:forgespi:$spi")
        .apply {
            if (login.isNotEmpty()) {
                loginRead()
            }
        }
}

forge(
    name = "forge13",
    mc = "1.13.2",
    fml = "25.0.223",
    bus = "0.9.3:service@jar",
    spi = "0.13.0",
    screen = "forge13",
    ticks = "forge13"
)
forge(
    name = "forge14",
    mc = "1.14.2",
    fml = "26.0.63",
    bus = "0.10.1:service@jar",
    spi = "0.13.0",
    screen = "forge14",
    ticks = "forge13"
)
forge(
    name = "forge144",
    mc = "1.14.4",
    fml = "28.2.30",
    bus = "1.0.0:service@jar",
    spi = "1.5.0",
    screen = "forge14",
    ticks = "forge16"
)
forge(
    name = "forge16",
    mc = "1.16.5",
    fml = "36.2.42",
    bus = "4.0.0",
    spi = "3.2.0",
    screen = "forge16",
    ticks = "forge16"
)
forgeApi(
    "forgeModern",
    "forge13",
    8,
    "forge:1.13.2-25.0.223:universal@jar",
    "forge:1.13.2-25.0.223:launcher@jar",
    "mergetool-api:1.0@jar"
)

fun event(name: String, release: Int, group: String, mc: String, adapter: String, loader: String, bus: String) {
    val srg = adapter.startsWith("srg")
    Adapter(project, name, release, if (srg) "srg" else "official", mc, group, if (srg) "lanSrg" else "lanOfficial")
        .uses(":client:vanilla", adapter).library("$loader:universal@jar").library(bus)
        .library("net.minecraftforge:mergetool-api:1.0@jar")
        .library("net.minecraftforge:fmlcore:1.17.1-37.1.1@jar")
}

event(
    name = "forge117",
    release = 16,
    group = "forge117",
    mc = "1.17.1",
    adapter = "srg16",
    loader = "net.minecraftforge:forge:1.17.1-37.1.1",
    bus = "net.minecraftforge:eventbus:5.0.3"
)
event(
    name = "forge118",
    release = 17,
    group = "forge118",
    mc = "1.18.2",
    adapter = "srg17",
    loader = "net.minecraftforge:forge:1.18-38.0.17",
    bus = "net.minecraftforge:eventbus:5.0.3"
)
event(
    name = "forge119",
    release = 17,
    group = "forge119",
    mc = "1.19.2",
    adapter = "srg19",
    loader = "net.minecraftforge:forge:1.19-41.1.0",
    bus = "net.minecraftforge:eventbus:6.0.0"
)
event(
    name = "forge121",
    release = 21,
    group = "forge119",
    mc = "1.21.1",
    adapter = "official21",
    loader = "net.minecraftforge:forge:1.19-41.1.0",
    bus = "net.minecraftforge:eventbus:6.0.0"
)
for (level in listOf(21, 25)) {
    event(
        name = "bus7$level",
        release = level,
        group = "forgeBus7",
        mc = "1.21.6",
        adapter = "official21",
        loader = "net.minecraftforge:forge:1.21.6-56.0.9",
        bus = "net.minecraftforge:eventbus:7.0-beta.10"
    )
}
forgeApi(
    "forgeContext",
    "bus721",
    21,
    "javafmllanguage:1.21.6-56.0.9@jar",
    "fmlcore:1.21.6-56.0.9@jar",
    "fmlloader:1.21.6-56.0.9@jar",
    "mergetool-api:1.0@jar"
)
