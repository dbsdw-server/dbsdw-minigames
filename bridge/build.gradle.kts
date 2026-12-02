plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    "bundle"(project(":travel"))
    compileOnly(project(":lang"))
    testImplementation(project(":lang"))
    compileOnly(libs.authme.core) { isTransitive = false }
    compileOnly(libs.viaversion.api)
    compileOnly(libs.floodgate.api)
    compileOnly(libs.discordsrv) { isTransitive = false }
    compileOnly(libs.placeholderapi) { isTransitive = false }
    compileOnly(libs.vault.api) { isTransitive = false }
    compileOnly(libs.packetevents.api) { isTransitive = false }
    compileOnly(libs.packetevents.spigot) { isTransitive = false }
}

tasks.jar {
    archiveBaseName = "DbsdwBridge"
}

// packetevents' manifests name jars next to them that only exist in its own build.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:-path")
}
