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
}

tasks.jar {
    archiveBaseName = "DbsdwBridge"
}
