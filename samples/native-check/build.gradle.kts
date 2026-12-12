// Native image check: ./gradlew :samples:native-check:nativeCompile, or build and run samples/native-check/Dockerfile.
plugins {
    id("vaxcer.kotlin-app")
    id("com.google.devtools.ksp")
    alias(libs.plugins.graalvm.native)
}

dependencies {
    implementation(project(":vaxcer"))
    implementation(project(":vaxcer-openapi"))
    implementation("tools.jackson.dataformat:jackson-dataformat-xml")
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    implementation("tools.jackson.dataformat:jackson-dataformat-csv")
    implementation("tools.jackson.dataformat:jackson-dataformat-cbor")
    implementation("tools.jackson.dataformat:jackson-dataformat-smile")
    ksp(project(":vaxcer-ksp"))
}

application {
    mainClass.set("io.vaxcer.samples.nativecheck.NativeCheckApplicationKt")
}

graalvmNative {
    toolchainDetection.set(false)
    binaries.named("main") {
        imageName.set("native-check")
        mainClass.set("io.vaxcer.samples.nativecheck.NativeCheckApplicationKt")
    }
}
