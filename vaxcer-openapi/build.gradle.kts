plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Generated OpenAPI 3.1 and 3.2 documents, classpath JSON contracts, and Swagger UI"

dependencies {
    api(project(":vaxcer-web"))
    compileOnly(libs.jakarta.validation.api)

    testImplementation(libs.jakarta.validation.api)
    testImplementation(libs.mockk)
}
