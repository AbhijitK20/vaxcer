plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Request routing, annotated controllers, JSON binding, and an HTTP client"

dependencies {
    api(project(":vaxcer-core"))
    api(project(":vaxcer-runtime"))
    api(libs.coroutines.core)
    api(platform(libs.jackson.bom))
    api(libs.jackson.databind)
    api(libs.jackson.module.kotlin)
    implementation(libs.slf4j.api)
    // Enable Jakarta Validation when the application includes hibernate-validator.
    compileOnly(libs.jakarta.validation.api)

    testImplementation(libs.hibernate.validator)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
}
