plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Opt-in local diagnostics for Vaxcer applications"

dependencies {
    api(project(":vaxcer-shell"))
    testImplementation(libs.coroutines.test)
}
