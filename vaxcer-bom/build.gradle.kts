import groovy.json.JsonSlurper
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    `java-platform`
    id("vaxcer.coordinates")
    id("vaxcer.publish")
}

description = "Version constraints for vaxcer libraries"

// Library build scripts may never run when only the BOM is requested.
val publishedLibraries = extra["publishedLibraries"] as List<*>
val coordinates = publishedLibraries.map { "$group:$it:$version" }.sorted()
dependencies {
    constraints {
        coordinates.forEach { api(it) }
    }
}

val verifyBom = tasks.register("verifyBom") {
    val pom = tasks.named("generatePomFileForMavenPublication").map { it.outputs.files.singleFile }
    val metadata = tasks.named("generateMetadataFileForMavenPublication").map { it.outputs.files.singleFile }
    inputs.files(pom, metadata)
    val expected = coordinates
    inputs.property("coordinates", expected)
    doLast {
        fun verify(source: String, actual: List<String>) {
            check(expected.isNotEmpty() && actual.sorted() == expected) {
                "Unexpected BOM constraints in $source. Expected $expected, found $actual"
            }
        }

        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.get())
        val managed = xml.getElementsByTagName("dependencyManagement").item(0) as? Element
            ?: error("Missing dependencyManagement in the BOM POM")
        val entries = managed.getElementsByTagName("dependency")
        verify("POM", List(entries.length) { index ->
            val entry = entries.item(index) as Element
            listOf("groupId", "artifactId", "version").joinToString(":") { entry.getElementsByTagName(it).item(0).textContent }
        })

        val module = JsonSlurper().parse(metadata.get()) as Map<*, *>
        val variants = module["variants"] as List<*>
        for (name in listOf("apiElements", "runtimeElements")) {
            val variant = variants.filterIsInstance<Map<*, *>>().single { it["name"] == name }
            val constraints = variant["dependencyConstraints"] as? List<*>
            verify(name, constraints.orEmpty().map {
                val entry = it as Map<*, *>
                val version = entry["version"] as Map<*, *>
                "${entry["group"]}:${entry["module"]}:${version["requires"]}"
            })
        }
    }
}

tasks.check { dependsOn(verifyBom) }
tasks.withType<AbstractPublishToMaven>().configureEach { dependsOn(verifyBom) }
