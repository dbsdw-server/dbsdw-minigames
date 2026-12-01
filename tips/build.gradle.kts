plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    compileOnly(project(":survivalcore"))
    compileOnly(project(":progress"))
    testImplementation(project(":lang"))
    testImplementation(project(":survivalcore"))
    testImplementation(project(":progress"))
}

tasks.jar {
    archiveBaseName = "DbsdwTips"
}
