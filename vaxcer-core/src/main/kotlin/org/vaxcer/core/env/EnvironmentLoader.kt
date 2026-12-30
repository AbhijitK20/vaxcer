package org.vaxcer.core.env

import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * Loads an [Environment] from these sources, in descending order of priority:
 *
 * 1. [overrides] supplied by the application
 * 2. System properties (`-Dvaxcer.server.port=9090`)
 * 3. Environment variables (`VAXCER_SERVER_PORT=9090`)
 * 4. Profile files `profile-{profile}.{toml,yaml,yml,json,xml}` (later profiles take precedence)
 * 5. Base files `profile.{toml,yaml,yml,json,xml}`
 *
 * Each stage reads from the classpath, then `./`, then `./config/`. Later locations take precedence.
 * Within the same location, formats take precedence in the order `toml`, `yaml` (`.yaml`, `.yml`), `json`, `xml`.
 * Legacy `application.toml` and `application-{profile}.toml` files remain supported through vaxcer 1.6.0 and load
 * before `profile` files at the same location.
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
    public fun load(literalOverrideKeys: Set<String>, traceSources: (Environment) -> Boolean): Environment =
        load(literalOverrideKeys, log::warn, traceSources)

    internal fun load(
        literalOverrideKeys: Set<String>,
        warn: (String) -> Unit,
        traceSources: (Environment) -> Boolean = { false },
    ): Environment {
        val high = listOf(
            PropertySource("overrides", overrides, literalOverrideKeys),
            PropertySource("system properties", systemProperties),
        )
        val base = stageFiles(profile = null)

        fun environment(files: List<ConfigFile>, active: List<String>, final: Boolean = false): Environment {
            val bindings = buildMap { files.forEach { putAll(it.bindings) } }
            val keys = if (final) ConfigurationMetadata.load(classLoader) else null
            val sources = buildList {
                addAll(high)
                add(this@EnvironmentLoader.mapEnvironment(bindings, keys, warn))
                files.asReversed().mapTo(this) { it.source }
            }
            if (keys != null) {
                for (source in high) keys.check(source, warn)
                for ((val source, val fileBindings = bindings) in files) {
                    keys.check(source, warn)
                    for (binding in fileBindings.values) keys.warnIfUnknown(binding.key, source.name, warn)
                }
            }
            // A placeholder must not revive a missing binding through an exact environment name.
            val fallback = if (bindings.isEmpty()) environmentVariables else {
                environmentVariables.filterKeys { PropertyKeys.canonical(it) !in bindings }
            }
            return Environment(sources, active, fallback, files.map { it.source.name }).also {
                if (final && traceSources(it)) it.recordOrigins(sources)
            }
        }
        val probe = environment(base.files, emptyList())
        val configured = probe.property<List<String>>(PROFILES_KEY).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val active = (profiles + configured).distinct()

        val stages = listOf(base) + active.map { stageFiles(it) }
        warnLegacyFiles(stages, warn)
        val files = stages.flatMap { it.files }
        return environment(files, active, final = true)
    }

    private data class StageFiles(
        val files: List<ConfigFile>,
        val legacyFiles: List<String>,
        val conflicts: List<Pair<String, List<String>>>,
    )

    private fun warnLegacyFiles(stages: List<StageFiles>, warn: (String) -> Unit) {
        val legacyFiles = stages.flatMap { it.legacyFiles }
        if (legacyFiles.isEmpty()) return
        val conflicts = stages.flatMap { it.conflicts }
        warn(buildString {
            append("Deprecated configuration file(s): ")
            append(legacyFiles.joinToString())
            append(". Rename 'application' files to 'profile' (such as 'profile.toml' or 'profile-{profile}.toml'); support continues through vaxcer 1.6.0.")
            if (conflicts.isNotEmpty()) {
                append(" Conflicting files at the same location: ")
                append(conflicts.joinToString("; ") { [legacy, current] -> "$legacy < ${current.joinToString()}" })
                append(" ('profile' files override only the keys they define).")
            }
        })
    }

    private fun ConfigurationKeys.check(source: PropertySource, warn: (String) -> Unit) {
        for (key in source.properties.keys) warnIfUnknown(key, source.name, warn)
    }

    private fun ConfigurationKeys.warnIfUnknown(key: String, source: String, warn: (String) -> Unit) {
        warning(key, source)?.let(warn)
    }

    private fun mapEnvironment(
        bindings: Map<String, EnvBinding>,
        keys: ConfigurationKeys?,
        warn: (String) -> Unit,
    ): PropertySource {
        val result = LinkedHashMap<String, String>()
        val literalKeys = mutableSetOf<String>()
        val explicitNames = bindings.values.mapTo(mutableSetOf()) { it.name }
        for ([name, value] in environmentVariables) {
            val key = PropertyKeys.fromEnvironmentVariable(name) ?: continue
            if (PropertyKeys.canonical(key) !in bindings) {
                // An explicitly bound variable can have an unrelated inferred name. Check its target in the file.
                if (name !in explicitNames) keys?.warnIfUnknown(key, "environment variable $name", warn)
                result[key] = value
            }
        }
        for ((val key, val name, val literal, val ignoreBlank) in bindings.values) {
            val value = environmentVariables[name] ?: continue
            if (ignoreBlank && value.isBlank()) continue
            result[key] = value
            if (literal) literalKeys += key
        }
        return PropertySource("environment variables", result, literalKeys)
    }

    /** Returns sources for one stage in ascending order of priority across classpath, `./`, and `./config/`. */
    private fun stageFiles(profile: String?): StageFiles {
        val files = ArrayList<ConfigFile>()
        val legacyFiles = ArrayList<String>()
        val conflicts = ArrayList<Pair<String, List<String>>>()
        // TODO: Remove legacy application.toml lookup after 1.6.0.
        @Suppress("DEPRECATION")
        val legacyName = legacyConfigFileName(profile)
        val baseName = if (profile == null) BASE_NAME else "$BASE_NAME-$profile"

        fun collect(read: (String) -> ConfigFile?) {
            val legacy = read(legacyName)
            val current = PROFILE_EXTENSIONS.mapNotNull { ext -> read("$baseName.$ext") }
            if (legacy != null) {
                files += legacy
                legacyFiles += legacy.source.name
                if (current.isNotEmpty()) {
                    conflicts += legacy.source.name to current.map { it.source.name }
                }
            }
            files += current
        }

        collect { name ->
            classLoader.getResourceAsStream(name)?.use {
                ConfigurationParser.parse("classpath:$name", name.substringAfterLast('.'), it)
            }
        }
        for (directory in listOf(workingDirectory, workingDirectory.resolve("config"))) {
            collect { name ->
                val file = directory.resolve(name)
                if (Files.isRegularFile(file)) {
                    Files.newInputStream(file).use {
                        ConfigurationParser.parse(file.toString(), name.substringAfterLast('.'), it)
                    }
                } else null
            }
        }
        return StageFiles(files, legacyFiles, conflicts)
    }

    public companion object {
        public const val PROFILES_KEY: String = "vaxcer.profiles.active"
        private const val BASE_NAME = "profile"
        // Ascending priority order: xml < json < yml < yaml < toml.
        private val PROFILE_EXTENSIONS = listOf("xml", "json", "yml", "yaml", "toml")
        private val log = LoggerFactory.getLogger(EnvironmentLoader::class.java)

        @Deprecated(
            message = "Use 'profile' configuration files instead. Support for application.toml and application-{profile}.toml continues through vaxcer 1.6.0.",
        )
        internal fun legacyConfigFileName(profile: String?): String =
            if (profile == null) "application.toml" else "application-$profile.toml"
    }
}
