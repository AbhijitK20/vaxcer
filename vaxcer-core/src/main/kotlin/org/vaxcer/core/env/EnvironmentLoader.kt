package org.vaxcer.core.env

import org.slf4j.LoggerFactory
import org.tomlj.Toml
import org.tomlj.TomlArray
import org.tomlj.TomlTable
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * Loads an [Environment] from these sources, in descending order of priority:
 *
 * 1. [overrides] supplied by the application
 * 2. System properties (`-Dvaxcer.server.port=9090`)
 * 3. Environment variables (`VAXCER_SERVER_PORT=9090`)
 * 4. Profile files `application-{profile}.toml` (later profiles take precedence)
 * 5. `application.toml`
 *
 * Each file is read from the classpath, then `./`, then `./config/`. Later locations take precedence.
 * Active profiles combine [profiles] with `vaxcer.profiles.active`, supplied as an array or a comma-separated string.
 */
public class EnvironmentLoader(
    private val overrides: Map<String, String> = emptyMap(),
    private val profiles: List<String> = emptyList(),
    private val classLoader: ClassLoader = Thread.currentThread().contextClassLoader ?: EnvironmentLoader::class.java.classLoader,
    private val workingDirectory: Path = Path.of("").toAbsolutePath(),
    private val systemProperties: Map<String, String> = System.getProperties().stringPropertyNames().associateWith { System.getProperty(it) },
    private val environmentVariables: Map<String, String> = System.getenv(),
) {
    public fun load(): Environment = load(emptySet())

    /** Uses the values of these exact [overrides] keys verbatim, including when other properties reference them. */
    public fun load(literalOverrideKeys: Set<String>): Environment = load(literalOverrideKeys) { false }

    /** Keep configuration source names only when the final environment enables diagnostics. */
    public fun load(literalOverrideKeys: Set<String>, traceSources: (Environment) -> Boolean): Environment {
        val high = listOf(
            PropertySource("overrides", overrides, literalOverrideKeys),
            PropertySource("system properties", systemProperties),
        )
        val base = configFiles("application.toml")

        fun environment(files: List<ConfigFile>, active: List<String>, final: Boolean = false): Environment {
            val bindings = buildMap { files.forEach { putAll(it.bindings) } }
            val keys = if (final) ConfigurationMetadata.load(classLoader) else null
            val sources = high + mapEnvironment(bindings, keys) + files.asReversed().map { it.source }
            if (keys != null) {
                for (source in high) keys.check(source)
                for (file in files) {
                    keys.check(file.source)
                    for (binding in file.bindings.values) keys.warnIfUnknown(binding.key, file.source.name)
                }
            }
            // A placeholder must not revive a missing binding through an exact environment name.
            val fallback = if (bindings.isEmpty()) environmentVariables else {
                environmentVariables.filterKeys { PropertyKeys.canonical(it) !in bindings }
            }
            return Environment(sources, active, fallback).also {
                if (final && traceSources(it)) it.recordOrigins(sources)
            }
        }
        val probe = environment(base, emptyList())
        val configured = probe.property<List<String>>(PROFILES_KEY).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val active = (profiles + configured).distinct()

        val profileFiles = active.flatMap { configFiles("application-$it.toml") }
        val files = base + profileFiles
        val loaded = files.map { it.source.name }
        log.info("Configuration files: {}, active profiles: {}", loaded.ifEmpty { listOf("none") }, active.ifEmpty { listOf("none") })
        return environment(files, active, final = true)
    }

    private data class EnvBinding(val key: String, val name: String, val literal: Boolean, val ignoreBlank: Boolean)
    private data class ConfigFile(val source: PropertySource, val bindings: Map<String, EnvBinding>)

    private fun ConfigurationKeys.check(source: PropertySource) {
        for (key in source.properties.keys) warnIfUnknown(key, source.name)
    }

    private fun ConfigurationKeys.warnIfUnknown(key: String, source: String) {
        warning(key, source)?.let { log.warn(it) }
    }

    private fun mapEnvironment(bindings: Map<String, EnvBinding>, keys: ConfigurationKeys?): PropertySource {
        val result = LinkedHashMap<String, String>()
        val literalKeys = mutableSetOf<String>()
        val explicitNames = bindings.values.mapTo(mutableSetOf()) { it.name }
        for ((name, value) in environmentVariables) {
            val key = PropertyKeys.fromEnvironmentVariable(name) ?: continue
            if (PropertyKeys.canonical(key) !in bindings) {
                // An explicitly bound variable can have an unrelated inferred name. Check its target in the file.
                if (name !in explicitNames) keys?.warnIfUnknown(key, "environment variable $name")
                result[key] = value
            }
        }
        for (binding in bindings.values) {
            val value = environmentVariables[binding.name] ?: continue
            if (binding.ignoreBlank && value.isBlank()) continue
            result[binding.key] = value
            if (binding.literal) literalKeys += binding.key
        }
        return PropertySource("environment variables", result, literalKeys)
    }

    /** Returns sources in ascending order of priority. */
    private fun configFiles(name: String): List<ConfigFile> = buildList {
        classLoader.getResourceAsStream(name)?.use { add(parse("classpath:$name", it)) }
        for (directory in listOf(workingDirectory, workingDirectory.resolve("config"))) {
            val file = directory.resolve(name)
            if (Files.isRegularFile(file)) Files.newInputStream(file).use { add(parse(file.toString(), it)) }
        }
    }

    private fun parse(name: String, input: InputStream): ConfigFile {
        val properties = LinkedHashMap<String, String>()
        try {
            val document = Toml.parse(input)
            require(!document.hasErrors()) { document.errors().joinToString("\n") }
            flatten("", document, properties)
            return ConfigFile(PropertySource(name, properties), parseBindings(document.getTable(ENV_BINDINGS)))
        } catch (e: Exception) {
            throw ConfigurationException("Cannot read configuration file '$name': ${e.message}", e)
        }
    }

    private fun parseBindings(table: TomlTable?): Map<String, EnvBinding> = buildMap {
        for ((key, options) in table?.entrySet().orEmpty()) {
            require(key.isNotBlank() && options is TomlTable) { "Expected a binding table for property '$key' under $ENV_BINDINGS" }
            val unknown = options.keySet() - setOf("name", "literal", "ignore-blank")
            require(unknown.isEmpty()) { "Unknown environment binding options for property '$key': ${unknown.joinToString()}" }
            val name = options.getString("name")
            require(!name.isNullOrBlank()) { "Environment binding for property '$key' requires a variable name" }
            val binding = EnvBinding(key, name, options.getBoolean("literal") ?: false, options.getBoolean("ignore-blank") ?: false)
            require(put(PropertyKeys.canonical(key), binding) == null) { "Duplicate environment binding for property '$key'" }
        }
    }

    private fun flatten(prefix: String, value: Any, into: MutableMap<String, String>) {
        if (prefix == ENV_BINDINGS) return
        when (value) {
            is TomlTable -> for ((key, item) in value.entrySet()) {
                // Preserve TOML keys with path separators as single map keys.
                val segment = if (key.isEmpty() || '.' in key || '[' in key) {
                    require(']' !in key) {
                        "TOML key '$key' cannot be represented as one configuration path segment (${value.inputPositionOf(listOf(key))})"
                    }
                    "[$key]"
                } else key
                flatten(if (prefix.isEmpty()) segment else "$prefix.$segment", item, into)
            }
            is TomlArray -> {
                if (value.isEmpty) into[prefix] = ""
                for (index in 0 until value.size()) flatten("$prefix[$index]", value[index], into)
            }
            else -> into[prefix] = value.toString()
        }
    }

    public companion object {
        public const val PROFILES_KEY: String = "vaxcer.profiles.active"
        private const val ENV_BINDINGS = "vaxcer.env"
        private val log = LoggerFactory.getLogger(EnvironmentLoader::class.java)
    }
}
