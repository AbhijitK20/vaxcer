plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.io.vaxcer.data.rabbitmq.RabbitMqProperties", "vaxcer.messaging.rabbitmq")
}

description = "RabbitMQ publisher and consumer support for Vaxcer"

dependencies {
    api(project(":vaxcer-core"))
    implementation(libs.rabbitmq.client)
    implementation(libs.coroutines.core)
    implementation(libs.slf4j.api)
    implementation(platform(libs.opentelemetry.bom))
    implementation(libs.opentelemetry.api)
    implementation(libs.opentelemetry.extension.kotlin)
    testImplementation(libs.coroutines.test)
}
