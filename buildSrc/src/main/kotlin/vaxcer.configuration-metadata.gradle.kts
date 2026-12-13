plugins {
    id("com.google.devtools.ksp")
}

dependencies {
    ksp(project(":vaxcer-ksp"))
}

// Framework configuration types use Environment.bind directly. Do not generate application registries.
ksp {
    arg("vaxcer.metadataOnly", "true")
}

tasks.matching { it.name == "kspTestKotlin" }.configureEach { enabled = false }
