plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.io.vaxcer.openapi.OpenApiProperties", "vaxcer.openapi")
    arg("vaxcer.key.vaxcer.openapi.source", "kotlin.String?")
    arg("vaxcer.key.vaxcer.openapi.exclude-paths", "kotlin.collections.Set<kotlin.String>")
    arg("vaxcer.key.vaxcer.openapi.spec-version", "kotlin.String")
}

description = "Generated OpenAPI 3.1 and 3.2 documents, classpath JSON contracts, and Swagger UI"

dependencies {
    api(project(":vaxcer-web"))
    compileOnly(libs.jakarta.validation.api)
    // Read @AccessPolicy only when vaxcer.security.enabled requires vaxcer-security on the classpath.
    compileOnly(project(":vaxcer-security"))

    testImplementation(libs.jakarta.validation.api)
    testImplementation(project(":vaxcer-security"))
    testImplementation(libs.mockk)
}
