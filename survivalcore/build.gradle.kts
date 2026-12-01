plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    testImplementation(project(":lang"))
}

tasks.jar {
    archiveBaseName = "DbsdwSurvival"
}
