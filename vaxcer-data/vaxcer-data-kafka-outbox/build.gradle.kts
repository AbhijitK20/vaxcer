plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.publish")
}

description = "Transactional SQL outbox for Kafka events"

dependencies {
    api(project(":vaxcer-data"))
    api(project(":vaxcer-data:vaxcer-data-kafka"))
    testImplementation(libs.mockk)
}
