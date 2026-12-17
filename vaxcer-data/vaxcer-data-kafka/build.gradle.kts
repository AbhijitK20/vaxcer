plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.kafka.KafkaProperties", "vaxcer.data.kafka")
}

description = "Kafka producer and consumer support for Vaxcer"

dependencies {
    api(project(":vaxcer-core"))
    api(libs.kafka.clients)
    implementation(libs.coroutines.core)
    implementation(libs.slf4j.api)
    // Only outboxes and SQL projections need a database.
    compileOnly(project(":vaxcer-data"))

    testImplementation(project(":vaxcer-data"))
    testImplementation(libs.mockk)
}
