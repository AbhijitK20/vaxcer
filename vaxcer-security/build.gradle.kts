plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.io.vaxcer.security.SecurityProperties", "vaxcer.security")
    arg("vaxcer.key.vaxcer.security.enabled", "kotlin.Boolean")
}

description = "Bearer JWT authentication and route authorization for Vaxcer"

dependencies {
    api(project(":vaxcer-web"))
    implementation(libs.nimbus.jose.jwt)
}
