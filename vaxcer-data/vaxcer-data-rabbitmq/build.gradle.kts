plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.rabbitmq.RabbitMqProperties", "vaxcer.messaging.rabbitmq")
}

description = "RabbitMQ publisher and consumer support for Vaxcer"

dependencies {
    api(project(":vaxcer-core"))
    implementation(libs.rabbitmq.client)
    implementation(libs.coroutines.core)
    implementation(libs.slf4j.api)
    compileOnly(platform(libs.opentelemetry.bom))
    compileOnly(libs.opentelemetry.api)
    compileOnly(libs.opentelemetry.extension.kotlin)

    testImplementation(platform(libs.opentelemetry.bom))
    testImplementation(libs.opentelemetry.api)
    testImplementation(libs.opentelemetry.extension.kotlin)
    testImplementation(libs.coroutines.test)
}
