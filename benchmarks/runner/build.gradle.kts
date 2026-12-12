plugins { id("vaxcer.kotlin-app") }
dependencies {
    implementation(platform(libs.netty.bom))
    implementation(libs.netty.codec.http)
    implementation(libs.netty.transport)
}
application { mainClass.set("bench.RunnerKt") }

// ./gradlew :benchmarks:runner:bench installs the three apps and benchmarks them in sequence.
tasks.register<JavaExec>("bench") {
    dependsOn(":benchmarks:vaxcer-app:installDist", ":benchmarks:ktor-app:installDist", ":benchmarks:webflux-app:installDist")
    val options = providers.gradleProperty("benchArgs").orNull?.trim()?.split(Regex("\\s+")).orEmpty()
    val targets = options.chunked(2).firstOrNull { it.first() == "--targets" }?.getOrNull(1)
    if ("ksp" in targets.orEmpty().lowercase().split(",")) dependsOn(":benchmarks:vaxcer-ksp-app:installDist")
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("bench.RunnerKt")
    workingDir = rootProject.projectDir
    args = options
}
