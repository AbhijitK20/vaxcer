---
description: Start a project from a GitHub template or the CLI, or add vaxcer to an existing Gradle app
---

# Getting started

Install JDK 25 and prepare a project. If you start from an empty directory, use one of these options to create a project that includes the Gradle or Maven Wrapper.

- [GitHub template](./project-templates): create a Gradle or Maven repository with a `/hello` example.
- [CLI](./project-cli): create a Gradle project and choose its package name and features.

If you have a Kotlin/JVM project with the Gradle Wrapper, follow the steps below to add vaxcer and send a request to `/greet/kim`.

## Dependencies

Add the following configuration to `build.gradle.kts`. See [Compatibility](#compatibility) for supported tool versions.

```kotlin
// build.gradle.kts
plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    application
}

repositories { mavenCentral() }

kotlin { jvmToolchain(25) }
application { mainClass.set("com.example.AppKt") }

dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
}
```

Check [Maven Central](https://central.sonatype.com/artifact/org.vaxcer/vaxcer/versions) for published versions. To use unreleased code from `main`, [include your local checkout](#build-from-source).

## Your first application

Save this code in `src/main/kotlin/com/example/App.kt`.

```kotlin
package com.example

import kotlinx.serialization.Serializable
import org.vaxcer.core.Service
import org.vaxcer.runVaxcer
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PathVariable

@Serializable
data class Greeting(val message: String)

@Service
class GreetingService {
    fun greet(name: String) = Greeting("hello, $name")
}

@Controller
class GreetingController(private val service: GreetingService) {
    @GetMapping("/greet/{name}")
    suspend fun greet(@PathVariable name: String): Greeting = service.greet(name)
}

class App

fun main() {
    runVaxcer<App>().awaitTermination()
}
```

`runVaxcer<App>()` looks for controllers and services in the package of `App` and its subpackages. `GreetingController` receives `GreetingService` through its constructor. The serialization plugin generates the [JSON serializer](./json) for the `@Serializable` class `Greeting`.

Start the server from the project root.

```bash
./gradlew run
```

When the startup log shows `Netty listening on 0.0.0.0:8080`, send a request to `/greet/kim` from another terminal. A `WARN` message about renamed packages appears at every launch. You can turn it off in the [startup log settings](./startup#entries).

```bash
curl localhost:8080/greet/kim
```

```json
{"message":"hello, kim"}
```

To use a [database](./data/rdb/), [Redis](./redis), or [KSP code generation](./ksp), add the module for each one to your dependencies.

## Configuration file

Set the port in `src/main/resources/profile.toml`.

```toml
[vaxcer.server]
port = 8081
```

The default port is `8080`. For other keys and defaults, see the [server configuration reference](/en/reference/configuration#server).

If you set a port in both the file and your code, the code takes precedence. This example starts the server on port `9090`.

```kotlin
fun main() {
    runVaxcer<App> {
        port = 9090
    }.awaitTermination()
}
```

## Lambda routes

Register routes as functions inside a `routes` block. You can use lambda routes and controllers in the same app.

```kotlin
import org.vaxcer.runVaxcer
import org.vaxcer.web.http.HttpResponse

fun main() {
    runVaxcer<App> {
        routes {
            get("/ping") { HttpResponse.ok("pong") }
            prefix("/api") {
                get("/items/{id}") { request -> HttpResponse.ok(request.pathVariable("id")) }
            }
        }
    }.awaitTermination()
}
```

To register only lambda routes without a dependency injection (DI) container, create the server with `vaxcer { }`.

```kotlin
import org.vaxcer.vaxcer
import org.vaxcer.web.http.HttpResponse

fun main() {
    vaxcer {
        port = 8080
        routes { get("/hello") { HttpResponse.ok("hello") } }
    }.start().awaitTermination()
}
```

## Shutdown

On `SIGTERM`, the server stops accepting connections. By default, it waits up to 10 seconds for active requests and then closes the container. Set `vaxcer.server.shutdown-grace-period` to change the wait.

To stop the app from code, call `stop()` on the `VaxcerApplication` that `runVaxcer` returns.

## Manage module versions with the BOM {#bom}

If you use several vaxcer libraries, import `vaxcer-bom` once and omit their versions. The BOM sets only versions, so add each library that you use.

```kotlin
// build.gradle.kts
dependencies {
    implementation(platform("org.vaxcer:vaxcer-bom:1.5.0"))
    implementation("org.vaxcer:vaxcer")
    implementation("org.vaxcer:vaxcer-data")
    testImplementation("org.vaxcer:vaxcer-test")
}
```

If you use [KSP](./ksp), also add the BOM to the `ksp` configuration. The BOM manages only the processor version. Set the version of the KSP Gradle plugin in `plugins`.

```kotlin
dependencies {
    ksp(platform("org.vaxcer:vaxcer-bom:1.5.0"))
    ksp("org.vaxcer:vaxcer-ksp")
}
```

In Maven, import the BOM in `dependencyManagement`.

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.vaxcer</groupId>
      <artifactId>vaxcer-bom</artifactId>
      <version>1.5.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
<dependencies>
  <dependency>
    <groupId>org.vaxcer</groupId>
    <artifactId>vaxcer</artifactId>
  </dependency>
</dependencies>
```

## Development snapshot {#development-snapshot}

To try a change before its release, add the snapshot repository next to Maven Central in the app's `build.gradle.kts`. This configuration uses the snapshot repository only for snapshots in the `org.vaxcer` group.

```kotlin
repositories {
    mavenCentral()
    maven("https://central.sonatype.com/repository/maven-snapshots/") {
        mavenContent {
            includeGroup("org.vaxcer")
            snapshotsOnly()
        }
    }
}

dependencies {
    implementation("org.vaxcer:vaxcer:<version>-SNAPSHOT")
}
```

Replace `<version>-SNAPSHOT` with the value of `releaseVersion` in [`gradle.properties`](https://github.com/vaxcer/vaxcer/blob/main/gradle.properties) on `main`. Use the same version for the other vaxcer modules. Not every change to `main` is published as a snapshot. If the change you need is missing, [build from source](#build-from-source).

## Build from source {#build-from-source}

To use unpublished changes or modify vaxcer, clone the [vaxcer repository](https://github.com/vaxcer/vaxcer) next to your app directory. Then add this line to the app's `settings.gradle.kts`.

```kotlin
includeBuild("../vaxcer")
```

Gradle builds the vaxcer modules from the local source, whatever version the dependency names.

## Replace the logging provider {#replace-the-logging-provider}

By default, `vaxcer` uses Logback to print logs at `INFO` and higher to the console. To change the log level or output format, add `src/main/resources/logback.xml` to the app.

To use another SLF4J 2.x provider, exclude Logback in the app's `build.gradle.kts` and add your provider. This configuration uses `slf4j-simple` for the app and its tests.

```kotlin
configurations.configureEach {
    exclude(group = "ch.qos.logback", module = "logback-classic")
}

dependencies {
    runtimeOnly("org.slf4j:slf4j-simple:2.0.20")
}
```

Keep only one SLF4J provider on the runtime classpath. To check, run `./gradlew dependencies --configuration runtimeClasspath`. For the behavior with several providers, see the [SLF4J documentation](https://www.slf4j.org/codes.html#multiple_bindings).

## Compatibility

You need JDK 25 to build vaxcer from source. Apps run on Java 25 or later.

| Component | Supported range | Verified versions |
|---|---|---|
| Java runtime | 25 or later | 25 (CI), 27 (sample app) |
| Kotlin compiler in the consuming project | 2.4 or later | 2.4.21, 2.5.0. Version 2.3 and earlier fail to compile because they cannot read the Kotlin metadata in vaxcer |
| KSP (when using `vaxcer-ksp`) | 2.3.x | 2.3.16 |
| GraalVM (native image) | GraalVM for JDK 25 | Oracle GraalVM 25.0.4, GraalVM Community 25 (CI) |
| Operating system | Any OS that can run the JDK | Linux, macOS |

This table lists the dependency versions that vaxcer uses. If your app sets a different version, check its compatibility.

| Library | Version |
|---|---|
| kotlinx-coroutines | 1.11.0 |
| Netty | 4.2.22.Final |
| kotlinx-serialization-json | 1.13.0 |
| SLF4J | 2.x API. The default runtime provider for `vaxcer` is Logback. [Replace the provider](#replace-the-logging-provider) |

The native epoll (Linux) and kqueue (macOS) libraries ship for x86_64 and aarch64. Other environments use NIO.
