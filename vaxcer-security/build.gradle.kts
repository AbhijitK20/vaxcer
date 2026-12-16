plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.io.vaxcer.security.SecurityProperties", "vaxcer.security")
    arg("vaxcer.key.vaxcer.security.enabled", "kotlin.Boolean")
    arg("vaxcer.bind.io.vaxcer.security.SessionProperties", "vaxcer.session")
    arg("vaxcer.key.vaxcer.session.enabled", "kotlin.Boolean")
}

description = "Bearer JWT authentication, route authorization, and HTTP sessions for Vaxcer"

dependencies {
    api(project(":vaxcer-web"))
    implementation(libs.nimbus.jose.jwt)
    // Only RedisSessionStore uses it. Applications that use that class add vaxcer-data-redis.
    compileOnly(project(":vaxcer-data:vaxcer-data-redis"))
}
