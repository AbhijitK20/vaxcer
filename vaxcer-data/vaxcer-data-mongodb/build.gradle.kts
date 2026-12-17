plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.mongodb.MongoProperties", "vaxcer.data.mongodb")
}

description = "MongoDB access through the MongoDB Kotlin coroutine driver"

dependencies {
    api(project(":vaxcer-core"))
    api(libs.mongodb.kotlin.coroutine)
    implementation(libs.coroutines.core)
    compileOnly(platform(libs.prometheus.bom))
    compileOnly(libs.prometheus.core)

    testImplementation(platform(libs.prometheus.bom))
    testImplementation(libs.prometheus.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
}
