package org.vaxcer.cli

import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.Properties
import kotlin.system.exitProcess

private const val USAGE = """Usage:
  vaxcer new <name> [--package <name>] [--features postgres,redis,security,openapi,ksp]
  vaxcer features
  vaxcer version
  vaxcer help"""

internal val versions: Properties = Properties().apply {
    Project::class.java.getResourceAsStream("versions.properties")!!.use { load(it) }
}

fun main(args: Array<String>) {
    try {
        if (args.isEmpty() || args.first() in listOf("help", "--help", "-h")) {
            println(USAGE)
            return
        }
        when (args.first()) {
            "new" -> {
                val project = Project.parse(args.drop(1))
                val target = Path.of(project.name)
                project.writeTo(target)
                println("Created $target. See $target/README.md for setup instructions.")
                println("cd $target")
                println(if (File.separatorChar == '/') "./gradlew run" else ".\\gradlew.bat run")
            }
            "features" -> Feature.entries.forEach { println("${it.id}  ${it.description}") }
            "version", "--version" -> println("vaxcer ${versions.getProperty("vaxcer")}")
            else -> throw IllegalArgumentException("Unknown command: ${args.first()}")
        }
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println(USAGE)
        exitProcess(2)
    } catch (e: FileAlreadyExistsException) {
        System.err.println("Path already exists: ${e.file}")
        exitProcess(1)
    } catch (e: IOException) {
        System.err.println("Cannot create project: ${e.message}")
        exitProcess(1)
    }
}

private fun Project.writeTo(target: Path) {
    val sources = files()
    // Reserve a new root before creating any files. Never merge into an existing directory.
    Files.createDirectory(target)
    for ((name, text) in sources) {
        val file = target.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, text.trimEnd() + "\n", CREATE_NEW)
    }
    for (name in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
        val file = target.resolve(name)
        Files.createDirectories(file.parent)
        val resource = Project::class.java.getResourceAsStream("project/$name") ?: throw IOException("Missing wrapper file: $name")
        resource.use { Files.copy(it, file) }
    }
    if (File.separatorChar == '/' && !target.resolve("gradlew").toFile().setExecutable(true, false)) {
        throw IOException("Cannot make $target/gradlew executable")
    }
}
