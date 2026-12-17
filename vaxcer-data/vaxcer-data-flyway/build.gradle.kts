plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.flyway.FlywayProperties", "vaxcer.data.flyway")
    arg("vaxcer.key.vaxcer.data.flyway.enabled", "kotlin.Boolean")
}

description = "Flyway database migrations during Vaxcer startup"

dependencies {
    api(project(":vaxcer-data"))
    api(libs.flyway.core)
}
