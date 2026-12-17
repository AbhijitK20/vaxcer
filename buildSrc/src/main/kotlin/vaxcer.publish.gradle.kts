import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import org.gradle.api.publish.maven.MavenPublication

// Apply this plugin to modules published to Maven Central through the Central Portal.
//
// Set these properties in ~/.gradle/gradle.properties or through ORG_GRADLE_PROJECT_ environment variables.
//   mavenCentralUsername, mavenCentralPassword       Central Portal user token
//   signingInMemoryKey, signingInMemoryKeyPassword   ASCII-armored GPG private key and passphrase
plugins {
    id("com.vanniktech.maven.publish.base")
}

val relocateLegacy = providers.gradleProperty("relocateLegacy").isPresent
val targetGroup = project.group.toString()
if (relocateLegacy) {
    check(project.version.toString() == "1.4.1") { "Relocation POMs are only valid for 1.4.1." }
    // The previous namespace has a separate publisher. Stage only the signed POMs for that account.
    publishing.repositories.maven {
        name = "relocation"
        url = uri(rootProject.layout.buildDirectory.dir("relocation"))
    }
    publishing.publications.create<MavenPublication>("relocation") {
        pom {
            packaging = "pom"
            distributionManagement {
                relocation {
                    groupId.set(targetGroup)
                }
            }
        }
    }
} else {
    pluginManager.apply("org.jetbrains.dokka")
}

mavenPublishing {
    if (!relocateLegacy) {
        configure(KotlinJvm(javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationHtml")))
        publishToMavenCentral(automaticRelease = false)
    }
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    coordinates(if (relocateLegacy) "io.github.vaxcer" else targetGroup, project.name, project.version.toString())
    pom {
        name.set(project.name)
        description.set(provider { project.description ?: "vaxcer: ${project.name}" })
        inceptionYear.set("2026")
        url.set("https://vaxcer.github.io/vaxcer/")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/license/mit")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("snowykte0426")
                name.set("snowykte0426")
                email.set("contact@vaxcer.org")
                url.set("https://github.com/snowykte0426")
            }
        }
        scm {
            url.set("https://github.com/vaxcer/vaxcer")
            connection.set("scm:git:https://github.com/vaxcer/vaxcer.git")
            developerConnection.set("scm:git:ssh://git@github.com/vaxcer/vaxcer.git")
        }
        issueManagement {
            system.set("GitHub Issues")
            url.set("https://github.com/vaxcer/vaxcer/issues")
        }
    }
}
