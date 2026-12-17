package io.vaxcer.cli

import io.vaxcer.cli.Feature.KSP
import io.vaxcer.cli.Feature.OPENAPI
import io.vaxcer.cli.Feature.POSTGRES
import io.vaxcer.cli.Feature.REDIS
import io.vaxcer.cli.Feature.SECURITY

/** Render the project in memory. The CLI writes it only after argument validation. */
internal fun Project.files(): Map<String, String> {
    val source = "src/main/kotlin/${packageName.replace('.', '/')}"
    return mapOf(
        "settings.gradle.kts" to """rootProject.name = "$name"""",
        "build.gradle.kts" to buildScript(),
        "gradle.properties" to "kotlin.code.style=official\norg.gradle.caching=true",
        ".gitignore" to ".gradle/\n.kotlin/\nbuild/\n.idea/\n*.iml\n.env",
        "$source/App.kt" to """
            package $packageName

            import io.vaxcer.runVaxcer

            class App

            fun main() {
                runVaxcer<App>().awaitTermination()
            }
        """.trimIndent(),
        "$source/HelloController.kt" to """
            package $packageName

            import io.vaxcer.web.annotation.Controller
            import io.vaxcer.web.annotation.GetMapping

            @Controller
            class HelloController {
                @GetMapping("/hello")
                fun hello(): Map<String, String> = mapOf("message" to "Hello, Vaxcer!")
            }
        """.trimIndent(),
        "src/main/resources/application.toml" to configuration(),
        "README.md" to readme(),
    )
}

private fun Project.buildScript(): String = buildString {
    val version = versions.getProperty("vaxcer")
    appendLine("plugins {")
    appendLine("""    kotlin("jvm") version "${versions.getProperty("kotlin")}"""")
    if (KSP in features) appendLine("""    id("com.google.devtools.ksp") version "${versions.getProperty("ksp")}"""")
    appendLine("    application")
    appendLine("}")
    appendLine()
    appendLine("repositories { mavenCentral() }")
    appendLine()
    appendLine("kotlin { jvmToolchain(25) }")
    appendLine("""application { mainClass.set("$packageName.AppKt") }""")
    appendLine()
    appendLine("dependencies {")
    appendLine("""    implementation("io.github.vaxcer:vaxcer:$version")""")
    if (POSTGRES in features) {
        appendLine("""    implementation("io.github.vaxcer:vaxcer-data:$version")""")
        appendLine("""    runtimeOnly("org.postgresql:r2dbc-postgresql:1.1.3.RELEASE")""")
    }
    if (REDIS in features) appendLine("""    implementation("io.github.vaxcer:vaxcer-data-redis:$version")""")
    if (SECURITY in features) appendLine("""    implementation("io.github.vaxcer:vaxcer-security:$version")""")
    // Development builds generate projects against the stable release on Maven Central.
    if (OPENAPI in features && version == "1.4.0") appendLine("""    implementation("io.github.vaxcer:vaxcer-openapi:$version")""")
    if (KSP in features) appendLine("""    ksp("io.github.vaxcer:vaxcer-ksp:$version")""")
    appendLine("}")
}

private fun Project.configuration(): String = buildString {
    appendLine("[vaxcer.server]")
    appendLine("port = 8080")
    if (POSTGRES in features) appendLine("""
        |# Set DB_PASSWORD and uncomment this section to connect to PostgreSQL.
        |# [vaxcer.data.datasource]
        |# url = "r2dbc:postgresql://localhost:5432/app"
        |# username = "app"
        |# password = "${'$'}{DB_PASSWORD}"
    """.trimMargin())
    if (REDIS in features) appendLine("""
        |# Start Redis and uncomment this section to connect.
        |# [vaxcer.data.redis]
        |# url = "redis://localhost:6379/0"
    """.trimMargin())
    if (SECURITY in features) appendLine("""
        |[vaxcer.security]
        |enabled = false
        |# issuer = "https://id.example.com"
        |# audience = "$name"
        |# jwks-uri = "https://id.example.com/.well-known/jwks.json"
        |
        |# [[vaxcer.security.routes]]
        |# method = "GET"
        |# path = "/hello"
        |# access = "AUTHENTICATED"
    """.trimMargin())
    if (OPENAPI in features) appendLine("""
        |[vaxcer.openapi]
        |enabled = true
        |title = "$name"
        |version = "1.0.0"
        |ui = true
    """.trimMargin())
}

private fun Project.readme(): String = buildString {
    appendLine("""
        # $name

        Install JDK 25. Run `./gradlew run` on macOS or Linux, or `.\gradlew.bat run` in Windows PowerShell.
        The first build downloads Gradle and the project dependencies.

        In another terminal, run `curl http://localhost:8080/hello` or open that address in a browser.
        The response is `{"message":"Hello, Vaxcer!"}`.

        Edit `src/main/resources/application.toml` to change the server configuration.
    """.trimIndent())
    appendLine()
    if (POSTGRES in features) appendLine("- Create the `app` database and user in PostgreSQL, set `DB_PASSWORD`, and uncomment the datasource section.")
    if (REDIS in features) appendLine("- Start Redis on port 6379 and uncomment the Redis section.")
    if (SECURITY in features) appendLine("- JWT authentication is disabled. Set the issuer, audience and JWKS URL for your provider. Uncomment the route policy and enable security to require a token for `GET /hello`.")
    if (OPENAPI in features) appendLine("- Visit `http://localhost:8080/openapi.json` or `http://localhost:8080/swagger-ui` to see the OpenAPI document.")
    if (KSP in features) appendLine("- KSP generates Vaxel definitions and handler calls during compilation.")
}
