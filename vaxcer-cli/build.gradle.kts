plugins {
    id("vaxcer.kotlin-app")
}

description = "Generate runnable Kotlin projects with the vaxcer command"

application {
    applicationName = "vaxcer"
    mainClass.set("org.vaxcer.cli.MainKt")
}

val versions = mapOf(
    "vaxcerVersion" to version.toString(),
    "kotlinVersion" to libs.versions.kotlin.get(),
    "kspVersion" to libs.versions.ksp.get(),
)

// The install scripts download these archives from fixed URLs on the documentation site.
tasks.distZip { archiveVersion = "" }
tasks.distTar { archiveVersion = "" }

tasks.processResources {
    inputs.properties(versions)
    filesMatching("org/vaxcer/cli/versions.properties") { expand(versions) }
    from(rootProject.layout.projectDirectory) {
        include("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")
        into("org/vaxcer/cli/project")
    }
}
