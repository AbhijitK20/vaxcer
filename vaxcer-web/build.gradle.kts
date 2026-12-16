plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.io.vaxcer.graphql.GraphQlProperties", "vaxcer.graphql")
}

description = "Request routing, annotated controllers, GraphQL, JSON binding, and an HTTP client"

kotlin.sourceSets.main { kotlin.srcDir("src/shared/kotlin") }

dependencies {
    api(project(":vaxcer-core"))
    api(project(":vaxcer-runtime"))
    api(libs.coroutines.core)
    api(platform(libs.jackson.bom))
    api(libs.jackson.databind)
    api(libs.jackson.module.kotlin)
    implementation(libs.slf4j.api)
    // Only applications that enable GraphQL need the engine and the Flow adapter.
    compileOnly(libs.graphql.java)
    compileOnly(libs.coroutines.reactive)
    // Enable Jakarta Validation when the application includes hibernate-validator.
    compileOnly(libs.jakarta.validation.api)
    // Enable each response format when the application includes its Jackson module.
    compileOnly(libs.jackson.dataformat.cbor)
    compileOnly(libs.jackson.dataformat.csv)
    compileOnly(libs.jackson.dataformat.smile)
    compileOnly(libs.jackson.dataformat.xml)
    compileOnly(libs.jackson.dataformat.yaml)

    testImplementation(libs.hibernate.validator)
    testImplementation(libs.graphql.java)
    testImplementation(libs.coroutines.reactive)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.jackson.dataformat.cbor)
    testImplementation(libs.jackson.dataformat.csv)
    testImplementation(libs.jackson.dataformat.smile)
    testImplementation(libs.jackson.dataformat.xml)
    testImplementation(libs.jackson.dataformat.yaml)
}
