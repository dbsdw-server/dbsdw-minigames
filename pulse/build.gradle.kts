plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    // Optional integrations, each touched only when that plugin runs on the server.
    compileOnly(project(":progress"))
    compileOnly(project(":core"))
    compileOnly(libs.placeholderapi) { isTransitive = false }
    testImplementation(project(":lang"))
}

tasks.jar {
    archiveBaseName = "DbsdwPulse"
}
