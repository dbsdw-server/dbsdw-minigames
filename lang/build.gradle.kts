plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    "bundle"(libs.maxmind.db)
    compileOnly(libs.placeholderapi) { isTransitive = false }
}

tasks.jar {
    archiveBaseName = "DbsdwLang"
}
