// Usage: plugins { id("com.google.devtools.ksp") }  dependencies { ksp("org.vaxcer:vaxcer-ksp") }
plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "KSP processor that generates Vaxel definitions, controller method invokers, and GraalVM reachability metadata"

dependencies {
    implementation(libs.ksp.api)
}
