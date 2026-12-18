rootProject.name = "p2ponline"

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val central = mavenCentral {
            providers.environmentVariable("P2PONLINE_MAVEN_CENTRAL").orNull?.let {
                setUrl(it)
            }
        }
        exclusiveContent {
            forRepository {
                ivy("https://piston-data.mojang.com/v1/objects/") {
                    patternLayout {
                        artifact("[revision]/[artifact].[ext]")
                    }
                    metadataSources {
                        artifact()
                    }
                }
            }
            filter {
                includeGroup("mojang.objects")
            }
        }
        val mirror = file(".gradle/compile-mirror")
        fun modules(url: String, vararg groups: String) {
            val patterns = groups.map { Regex.escape(it) + "(\\..*)?" }
            val sources = buildList {
                if (mirror.isDirectory) {
                    add(maven(mirror) {
                        name = "mirror" + groups.first().replace(".", "_")
                        metadataSources {
                            mavenPom()
                            artifact()
                        }
                        content {
                            patterns.forEach(::includeGroupByRegex)
                        }
                    })
                }
                add(maven(url) {
                    if (url == "https://maven.minecraftforge.net/") {
                        metadataSources {
                            mavenPom()
                            artifact()
                        }
                    }
                })
            }
            exclusiveContent {
                forRepositories(*sources.toTypedArray())
                filter {
                    patterns.forEach(::includeGroupByRegex)
                }
            }
        }

        modules("https://libraries.minecraft.net/", "com.mojang")
        modules(central.url.toString(), "org.lwjgl.lwjgl")
        modules("https://maven.fabricmc.net/", "net.fabricmc")
        modules("https://maven.terraformersmc.com/releases/", "com.terraformersmc")
        modules("https://maven.minecraftforge.net/", "net.minecraftforge", "de.oceanlabs.mcp")
        modules("https://maven.neoforged.net/releases/", "net.neoforged")
    }
}

include("common", "client", "fabric", "forge", "neoforge", "agent")
include("game-api", "client:vanilla")
project(":game-api").projectDir = file("gradle/game-api")
