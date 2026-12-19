plugins {
    java
}
java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

// The root and game-api build scripts read the version tables during configuration
val versions = sourceSets.create("versions")
val generateVersions = tasks.register<JavaExec>("generateVersions") {
    val root = layout.projectDirectory.dir("..")
    workingDir(root)
    classpath = versions.runtimeClasspath
    mainClass.set("cn.gtemc.p2ponline.buildlogic.GenerateVersions")
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    outputs.files(root.file(".gradle/versions/targets.csv"), root.file(".gradle/versions/clients.csv"))
    val refresh = gradle.startParameter.isRefreshDependencies
    outputs.upToDateWhen { !refresh }
    if (gradle.startParameter.isOffline) {
        args("--offline")
    }
}

tasks.jar {
    dependsOn(generateVersions)
}

repositories {
    mavenCentral {
        providers.environmentVariable("P2PONLINE_MAVEN_CENTRAL").orNull?.let {
            setUrl(it)
        }
    }
    maven("https://maven.fabricmc.net/") {
        content {
            includeGroup("net.fabricmc")
        }
    }
}
dependencies {
    compileOnly(gradleApi())
    implementation("net.fabricmc:mapping-io:0.7.1")
    implementation("org.ow2.asm:asm-commons:9.9.1")
    implementation("org.tukaani:xz:1.10")
}
