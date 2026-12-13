plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    "bundle"(project(":travel"))
    compileOnly(project(":lang"))
    testImplementation(project(":lang"))
    compileOnly(project(":core"))
    testImplementation(project(":core"))
}

tasks.jar {
    archiveBaseName = "DbsdwEvent"
}
