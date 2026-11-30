plugins {
    id("dbsdw.paper-plugin")
}

tasks.jar {
    archiveBaseName = "MinigameCore"
}

dependencies {
    compileOnly(project(":lang"))
    testImplementation(project(":lang"))
    "bundle"(project(":travel"))
    compileOnly(libs.voicechat.api)
}
