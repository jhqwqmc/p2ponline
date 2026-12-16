import cn.gtemc.p2ponline.buildlogic.Adapter

plugins {
    `java-base`
}

Adapter(project, "srg16", 16, "srg", "1.17.1", "srg", "srgPose", "pose", "literal", "joinSrg")
Adapter(project, "srg17", 17, "srg", "1.18.2", "srg", "srgPose", "pose", "literal", "joinSrg")
Adapter(project, "srg19", 17, "srg", "1.19.2", "srg", "srgPose", "pose19", "text", "joinSrg")
Adapter(project, "srg193", 17, "srg", "1.19.4", "srg", "srgPose", "pose193", "builder", "joinSrg")
Adapter(project, "srg20", 17, "srg", "1.20.1", "srg", "graphics", "builder", "joinSrg20")
    .library("net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7").loginMixin()

// All of these adapters run on versions with a separate log-address formatter
fun modern(name: String, release: Int, namespace: String, mc: String, vararg parts: String) =
    Adapter(project, name, release, namespace, mc, "address", *parts)
        .library("net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7")

modern("srg202", 17, "srg", "1.20.4", "srg", "plain", "builder", "joinSrg202")
modern("official17", 17, "official", "1.20.4", "official", "vanilla", "render", "keys", "share", "join202")
modern("official21", 21, "official", "1.21.1", "official", "vanilla", "render", "keys", "share", "join205")
modern("layered21", 21, "official", "1.21.6", "official", "vanilla", "render", "keys", "share", "join205")
modern("keyInput21", 21, "official", "1.21.11", "official", "vanilla", "render", "keyInput", "share", "join205")
modern("official25", 25, "official", "26.1", "official", "vanilla", "extract", "keyInput", "share", "join205")
modern("gui25", 25, "official", "26.2", "official", "gui", "extract", "keyInput", "multiplayerOptions", "join205")
modern("gui253", 25, "official", "26.3", "official", "gui", "extract", "keyInput", "worldOptions", "join205")
modern("gui254", 25, "official", "26.4", "official", "gui", "extract4", "keyInput", "worldOptions", "join205")
