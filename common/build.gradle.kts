plugins {
    `java-library`
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
sourceSets.create("bundled")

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
