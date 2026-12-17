plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

description = "Coroutine gRPC services and clients with dedicated and shared HTTP/2 ports"

ksp {
    arg("vaxcer.bind.org.vaxcer.grpc.GrpcProperties", "vaxcer.grpc")
}

dependencies {
    api(project(":vaxcer"))
    api(platform(libs.grpc.bom))
    api(libs.grpc.kotlin.stub)
    api(libs.grpc.protobuf)
    implementation(libs.grpc.netty)
    implementation(libs.grpc.services)
    implementation(platform(libs.netty.bom))
    implementation(libs.netty.codec.http2)

    compileOnly(project(":vaxcer-security"))
    compileOnly(platform(libs.prometheus.bom))
    compileOnly(libs.prometheus.core)
    compileOnly(platform(libs.opentelemetry.bom))
    compileOnly(libs.opentelemetry.api)
    compileOnly(libs.opentelemetry.extension.kotlin)
}
