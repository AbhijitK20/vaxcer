import com.vanniktech.maven.publish.JavaPlatform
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

val isPlatform = plugins.hasPlugin("java-platform")
val targetGroup = project.group.toString()
// A separate Central Portal account owns the previous group. Stage signed POMs that point to the new group for a manual upload.
val relocateLegacy = providers.gradleProperty("relocateLegacy").isPresent
if (relocateLegacy) {
    publishing.repositories.maven {
        name = "relocation"
        url = uri(rootProject.layout.buildDirectory.dir("relocation"))
    }
    publishing.publications.create<MavenPublication>("relocation") {
        pom {
            packaging = "pom"
            distributionManagement { relocation { groupId.set(targetGroup) } }
        }
    }
} else {
    pluginManager.apply("com.vanniktech.maven.publish")
    if (!isPlatform) pluginManager.apply("org.jetbrains.dokka")
}

mavenPublishing {
    if (!relocateLegacy) {
        if (isPlatform) configure(JavaPlatform())
        else configure(KotlinJvm(javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationHtml")))
        publishToMavenCentral(automaticRelease = false) // Review and publish the upload in the Central Portal.
    }
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    coordinates(if (relocateLegacy) "io.github.vaxcer" else targetGroup, project.name, project.version.toString())
    pom {
        name.set(project.name)
        description.set(provider { project.description ?: "vaxcer: ${project.name}" })
        inceptionYear.set("2026")
        url.set("https://vaxcer.org/")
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
