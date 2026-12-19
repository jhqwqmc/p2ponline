plugins {
    `java-library`
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
sourceSets.create("bundled")

val nodes = sourceSets.create("nodes") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().runtimeClasspath
}
sourceSets.test {
    compileClasspath += nodes.output
    runtimeClasspath += nodes.output
}

tasks.register<JavaExec>("generateNodes") {
    classpath = nodes.runtimeClasspath
    mainClass.set("cn.gtemc.p2ponline.net.GenerateNodes")
    args(layout.buildDirectory.dir("nodes").get().asFile.absolutePath)
}

val bundled = layout.buildDirectory.file("generated/nodes/nodes.json")
val bundleNodes = tasks.register<JavaExec>("bundleNodes") {
    classpath = nodes.runtimeClasspath
    mainClass.set("cn.gtemc.p2ponline.net.BundleNodes")
    args(bundled.get().asFile.absolutePath, rootProject.file(".gradle/nodes").absolutePath,
            gradle.startParameter.isOffline.toString(), layout.buildDirectory.dir("nodes").get().asFile.absolutePath)
    mustRunAfter("generateNodes")
    outputs.file(bundled)
    outputs.upToDateWhen { false }
}
configurations.consumable("bundledNodes") {
    outgoing.artifact(bundled) { builtBy(bundleNodes) }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:-options")
}

dependencies {
    implementation(libs.eddsa)
    implementation(libs.websocket)
    implementation(libs.toml)
}
