plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Transactional SQL read models for Kafka events"

dependencies {
    api(project(":vaxcer-data:vaxcer-data-kafka"))
    api(project(":vaxcer-data"))
    testImplementation(libs.mockk)
}
