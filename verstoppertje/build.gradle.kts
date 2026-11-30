plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    testImplementation(project(":lang"))
    compileOnly(project(":core"))
    testImplementation(project(":core"))
}

tasks.jar {
    archiveBaseName = "Verstoppertje"
}
