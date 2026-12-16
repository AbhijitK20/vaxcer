// Test dependency: testImplementation("io.github.vaxcer:vaxcer-test")
plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "JUnit Jupiter extension, HTTP clients, and test doubles for vaxcer applications"

dependencies {
    api(project(":vaxcer"))
    api(project(":vaxcer-mail"))
    implementation(platform(libs.netty.bom))
    implementation(libs.netty.codec.http)
    compileOnly(libs.jakarta.validation.api)
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter.api)
}
