rootProject.name = "vaxcer"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

fun includePublishedLibraries(vararg paths: String) {
    include(*paths)
    val modules = paths.map { it.substringAfterLast(':') }
    gradle.lifecycle.beforeProject {
        if (path == ":vaxcer-bom") extra["publishedLibraries"] = modules
    }
    gradle.lifecycle.afterProject {
        if (path != ":vaxcer-bom") {
            check(pluginManager.hasPlugin("vaxcer.publish") == (path.removePrefix(":") in paths)) {
                "The vaxcer.publish plugin and the published library list disagree for $path"
            }
        }
    }
}

includePublishedLibraries(
    "vaxcer",
    "vaxcer-core",
    "vaxcer-shell",
    "vaxcer-runtime",
    "vaxcer-grpc",
    "vaxcer-web",
    "vaxcer-mail",
    "vaxcer-data",
    "vaxcer-data:vaxcer-data-exposed",
    "vaxcer-data:vaxcer-data-flyway",
    "vaxcer-data:vaxcer-data-json",
    "vaxcer-data:vaxcer-data-komapper",
    "vaxcer-data:vaxcer-data-mongodb",
    "vaxcer-data:vaxcer-data-kafka",
    "vaxcer-data:vaxcer-data-kafka-outbox",
    "vaxcer-data:vaxcer-data-kafka-projection",
    "vaxcer-data:vaxcer-data-rabbitmq",
    "vaxcer-data:vaxcer-data-redis",
    "vaxcer-metrics",
    "vaxcer-tracing",
    "vaxcer-graphql",
    "vaxcer-openapi",
    "vaxcer-security",
    "vaxcer-test",
    "vaxcer-ksp",
)

include(
    "vaxcer-bom",
    "vaxcer-cli",
    "samples:hello",
    "samples:native-check",
    "benchmarks:vaxcer-app",
    "benchmarks:vaxcer-ksp-app",
    "benchmarks:mixed",
    "benchmarks:ktor-app",
    "benchmarks:webflux-app",
    "benchmarks:runner",
)
