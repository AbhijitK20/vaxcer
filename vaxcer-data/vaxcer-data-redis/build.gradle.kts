// Redis support through the Lettuce coroutine API.
plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.redis.RedisProperties", "vaxcer.data.redis")
    arg("vaxcer.key.vaxcer.data.redis.fail-fast", "kotlin.Boolean")
}

description = "Redis access through the Lettuce coroutine API"

dependencies {
    api(project(":vaxcer-core"))
    api(libs.lettuce.core)
    api(libs.coroutines.core)
    implementation(libs.coroutines.reactive)
    implementation(libs.slf4j.api)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
}
