plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    compileOnly(project(":lang"))
    compileOnly(project(":survivalcore"))
    compileOnly(project(":progress"))
    compileOnly(libs.placeholderapi) { isTransitive = false }
    testImplementation(project(":lang"))
    testImplementation(project(":survivalcore"))
}

tasks.jar {
    archiveBaseName = "DbsdwMuseum"
}
