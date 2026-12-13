plugins {
    id("dbsdw.paper-plugin")
}

// Vulcan is a paid plugin with no Maven repository. The few API types DbsdwWatch uses are
// declared in src/vulcanStub with the exact signatures of Vulcan 2.9.7.29 (read with javap).
// They are compiled against but never packaged: on the server the real Vulcan classes are used.
val vulcanStub: SourceSet = sourceSets.create("vulcanStub")

dependencies {
    "vulcanStubCompileOnly"(libs.paper.api)
    compileOnly(vulcanStub.output)
    testImplementation(vulcanStub.output)
    compileOnly(libs.viaversion.api) { isTransitive = false }
    compileOnly(project(":lang"))
    compileOnly(project(":core"))
    testImplementation(project(":lang"))
}

tasks.jar {
    archiveBaseName = "DbsdwWatch"
}
