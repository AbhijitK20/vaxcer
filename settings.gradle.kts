rootProject.name = "vaxcer"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include(
    "vaxcer",
    "vaxcer-core",
    "vaxcer-shell",
    "vaxcer-devtools",
    "vaxcer-cli",
    "vaxcer-runtime",
    "vaxcer-web",
    "vaxcer-data",
    "vaxcer-data:vaxcer-data-exposed",
    "vaxcer-data:vaxcer-data-flyway",
    "vaxcer-data:vaxcer-data-json",
    "vaxcer-data:vaxcer-data-komapper",
    "vaxcer-data:vaxcer-data-kafka",
    "vaxcer-data:vaxcer-data-kafka-outbox",
    "vaxcer-data:vaxcer-data-kafka-projection",
    "vaxcer-data:vaxcer-data-redis",
    "vaxcer-metrics",
    "vaxcer-tracing",
    "vaxcer-openapi",
    "vaxcer-security",
    "vaxcer-test",
    "vaxcer-ksp",
    "samples:hello",
    "samples:native-check",
    "benchmarks:vaxcer-app",
    "benchmarks:vaxcer-ksp-app",
    "benchmarks:mixed",
    "benchmarks:ktor-app",
    "benchmarks:webflux-app",
    "benchmarks:runner",
)
