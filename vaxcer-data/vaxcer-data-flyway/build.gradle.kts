plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Flyway database migrations during Vaxcer startup"

dependencies {
    api(project(":vaxcer-data"))
    api(libs.flyway.core)
}
