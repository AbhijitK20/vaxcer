// Usage: plugins { id("com.google.devtools.ksp") }  dependencies { ksp("io.github.vaxcer:vaxcer-ksp") }
plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "KSP processor that generates Vaxel definitions, controller method invokers, and GraalVM reachability metadata"

dependencies {
    implementation(libs.ksp.api)
}

// Use the runtime SQL lexer without adding the database stack to KSP.
kotlin.sourceSets.main { kotlin.srcDir(rootProject.file("vaxcer-data/src/shared/kotlin")) }
