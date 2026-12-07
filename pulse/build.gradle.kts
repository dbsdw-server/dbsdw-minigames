plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    // Optional integrations, each touched only when that plugin runs on the server.
    compileOnly(project(":progress"))
    compileOnly(project(":core"))
    compileOnly(libs.placeholderapi) { isTransitive = false }
    compileOnly(libs.plan.api) { isTransitive = false }
    testImplementation(project(":lang"))
    testImplementation(libs.plan.api) { isTransitive = false }
}

tasks.jar {
    archiveBaseName = "DbsdwPulse"
}
