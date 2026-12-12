plugins { id("vaxcer.kotlin-app") }

dependencies {
    implementation(project(":vaxcer"))
}

sourceSets["main"].resources.srcDir("../vaxcer-app/src/main/resources")
application { mainClass.set("mixed.MixedKt") }

tasks.register<Exec>("bench") {
    dependsOn(tasks.installDist)
    val java = javaToolchains.launcherFor(java.toolchain).get().executablePath.asFile
    val libs = layout.buildDirectory.dir("install/mixed/lib").get().asFile
    val results = layout.buildDirectory.dir("results").get().asFile
    commandLine("python3", file("load.py"), java, "${libs.absolutePath}/*", results)
}
