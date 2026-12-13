plugins {
    id("dbsdw.paper-plugin")
}

// BetterTeams and Vault have no Maven repository we use. The few API types DbsdwClaims touches are declared in
// src/apiStub with the exact signatures of BetterTeams 5.1.9 and VaultUnlocked 2.20.3 (read with javap from the jars
// on server 4). They are compiled against but never packaged: on the server the real classes are used.
val apiStub: SourceSet = sourceSets.create("apiStub")

dependencies {
    "apiStubCompileOnly"(libs.paper.api)
    compileOnly(apiStub.output)
    testImplementation(apiStub.output)
    compileOnly(project(":lang"))
    compileOnly(project(":survivalcore"))
    testImplementation(project(":survivalcore"))
    compileOnly(libs.placeholderapi) { isTransitive = false }
    compileOnly(libs.floodgate.api) { isTransitive = false }
    testImplementation(project(":lang"))
}

tasks.jar {
    archiveBaseName = "DbsdwClaims"
}
