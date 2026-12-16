import cn.gtemc.p2ponline.buildlogic.Adapter

plugins {
    `java-base`
}

// Mod Menu loads this entrypoint only when installed
fun fabric(name: String, release: Int, mc: String, vararg parts: String): Adapter {
    val legacy = release == 8
    val menu = if (legacy) "modMenuLegacy" else "modMenu"
    val menuVersion = if (legacy) "1.10.7" else "2.0.17"
    return Adapter(project, name, release, "intermediary", mc, "common", menu, *parts)
        .library("com.terraformersmc:modmenu:$menuVersion@jar")
        .library("net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7")
        .apply {
            if ("address" !in parts) {
                loginMixin()
            }
        }
}

// 1.15 moved skin binding to RenderSystem before the screen API changed in 1.16
fabric("oldButtons", 8, "1.14", "legacy", "glState", "repeat", "connectLegacy")
fabric("oldButtons15", 8, "1.15", "legacy", "texture", "repeat", "connectLegacy")
fun fabricComponents(name: String, release: Int, mc: String, vararg parts: String, keys: String = "keys") =
    fabric(name, release, mc, "components", keys, *parts)
fabricComponents("widgets", 8, "1.16", "v16", "widgetFields", "matrix", "texture", "literal", "repeat", "connectLegacy")
fabricComponents("matrix16", 16, "1.17", "modern", "widgetFields", "matrix", "shader", "literal", "repeat", "connect")
fabricComponents("matrix17", 17, "1.18.2", "modern", "widgetFields", "matrix", "shader", "literal", "repeat", "connect")
fabricComponents("text", 17, "1.19", "modern", "widgetFields", "matrix", "shader", "text", "repeat", "connect")
fabricComponents("builder", 17, "1.19.3", "modern", "matrix", "shader", "builder", "connect")
fabricComponents("draw", 17, "1.20.1", "modern", "graphics", "draw", "builder")
fabricComponents("plain17", 17, "1.20.2", "modern", "graphics", "skins", "plain", "builder", "address")
fabricComponents("plain21", 21, "1.21.1", "modern", "graphics", "skins", "initial", "builder", "address")
fabricComponents("layered21", 21, "1.21.6", "modern", "graphics", "skins", "initial", "builder", "address")
fabricComponents("keyInput21", 21, "1.21.11", "modern", "graphics", "skins", "initial", "builder", "address", keys = "keyInput")
Adapter(project, "named", 25, "official", "26.1", "named", "modMenu")
    .library("com.terraformersmc:modmenu:18.0.2@jar")
    .library("net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7")
    .uses(":client:vanilla", "official25")
