plugins {
    id("dbsdw.paper-plugin")
}

dependencies {
    "bundle"(libs.maxmind.db)
}

tasks.jar {
    archiveBaseName = "DbsdwLang"
}
