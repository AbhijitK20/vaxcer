plugins {
    id("org.jetbrains.kotlin.jvm")
    id("vaxcer.coordinates")
}

val libs = versionCatalogs.named("libs")

kotlin {
    jvmToolchain(25)
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

dependencies {
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Limit each test and lifecycle method, including @BeforeAll, so a stalled test cannot block the build.
    systemProperty("junit.jupiter.execution.timeout.default", "2m")
}
