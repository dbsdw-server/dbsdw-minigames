plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    compileOnly(project(":survivalcore"))
    testImplementation(project(":lang"))
    testImplementation(project(":survivalcore"))
}

tasks.jar {
    archiveBaseName = "DbsdwProgress"
}
