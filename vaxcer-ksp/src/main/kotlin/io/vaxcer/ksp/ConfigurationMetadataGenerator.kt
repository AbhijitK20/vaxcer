package io.vaxcer.ksp

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias

/** Describes constructor parameters without evaluating their default expressions or reading application settings. */
internal class ConfigurationMetadataGenerator(
    private val generator: CodeGenerator,
    private val options: Map<String, String>,
) {
    // Library modules bind some types directly and must not generate application component registries.
    val metadataOnly = options["vaxcer.metadataOnly"] == "true"

    fun generate(classes: List<KSClassDeclaration>, files: List<KSFile>) {
        val properties = mutableListOf<ConfigurationKey>()
        for (type in classes) {
            val prefix = if (metadataOnly) {
                options["vaxcer.bind.${type.qualifiedName?.asString()}"]
            } else {
                type.annotation(CONFIGURATION_PROPERTIES)?.argument("prefix") as? String
            }
            if (prefix != null) collect(type, prefix, emptySet(), properties)
        }
        if (metadataOnly) {
            // Individual settings read with Environment.property or getOrDefault.
            for ((key, type) in options) {
                if (!key.startsWith("vaxcer.key.")) continue
                properties += ConfigurationKey(
                    key.removePrefix("vaxcer.key."), type.removeSuffix("?"),
                    nullable = type.endsWith('?'), hasDefault = !type.endsWith('?'),
                )
            }
        }
        if (properties.isEmpty()) return
        val inputs = Dependencies(aggregating = true, *files.toTypedArray())
        generator.createNewFileByPath(inputs, "META-INF/vaxcer/configuration-metadata", "json").bufferedWriter().use { out ->
            out.write("{\n  \"version\": 1,\n  \"properties\": [\n")
            out.write(properties.distinct().sortedBy { it.name }.joinToString(",\n") { "    " + it.render() })
            out.write("\n  ]\n}\n")
        }
    }

    private fun collect(
        owner: KSClassDeclaration,
        prefix: String,
        parents: Set<String>,
        keys: MutableList<ConfigurationKey>,
    ) {
        val ownerName = owner.qualifiedName?.asString() ?: return
        if (ownerName in parents) return
        val parameters = owner.primaryConstructor?.parameters ?: return
        val docs = owner.getDeclaredProperties().associate { it.simpleName.asString() to it.docString?.trim() }
        val tags = DOC_TAG.findAll(owner.docString.orEmpty()).associate { it.groupValues[1] to it.groupValues[2].trim() }
        for (parameter in parameters) {
            val name = parameter.name?.asString() ?: continue
            val path = propertyPath(prefix, name)
            val type = parameter.type.resolve()
            val leaf = element(type, path)
            val nested = actual(leaf.first) as? KSClassDeclaration
            val enums = if (nested?.classKind == ClassKind.ENUM_CLASS) {
                nested.declarations.filterIsInstance<KSClassDeclaration>()
                    .filter { it.classKind == ClassKind.ENUM_ENTRY }.map { it.simpleName.asString() }.toList()
            } else emptyList()
            val objectType = nested?.takeIf { it.classKind == ClassKind.CLASS && !it.isScalar() }
            val emptyObject = objectType?.primaryConstructor?.parameters?.all { it.hasDefault || it.type.resolve().isMarkedNullable } == true
            keys += ConfigurationKey(
                path, typeLabel(type), type.isMarkedNullable, parameter.hasDefault,
                emptyBinding = path != leaf.second || emptyObject,
                enumValues = enums,
                description = docs[name]?.takeIf { it.isNotBlank() } ?: tags[name],
            )
            if (objectType != null) collect(objectType, leaf.second, parents + ownerName, keys)
        }
    }

    /** Add a placeholder for each list index or map key on the way to a nested property. */
    private tailrec fun element(type: KSType, path: String): Pair<KSType, String> {
        val container = actual(type).qualifiedName?.asString()
        val suffix = when (container) {
            "kotlin.collections.Map", "kotlin.collections.MutableMap" -> ".*"
            in COLLECTIONS, "kotlin.collections.Set", "kotlin.collections.MutableSet", "kotlin.collections.MutableList" -> "[]"
            else -> return type to path
        }
        val value = type.arguments.lastOrNull()?.type?.resolve() ?: return type to path
        return element(value, path + suffix)
    }

    private fun typeLabel(type: KSType): String {
        val declaration = type.declaration
        if (declaration is KSTypeAlias) return typeLabel(declaration.type.resolve())
        val name = declaration.qualifiedName?.asString() ?: return type.toString()
        if (type.arguments.isEmpty()) return name
        return name + type.arguments.joinToString(", ", "<", ">") {
            val nested = it.type?.resolve() ?: return@joinToString "*"
            typeLabel(nested) + if (nested.isMarkedNullable) "?" else ""
        }
    }

    private fun KSClassDeclaration.isScalar(): Boolean {
        val name = qualifiedName?.asString() ?: return true
        return name.startsWith("kotlin.") || name.startsWith("java.") || name == "io.vaxcer.core.convert.DataSize"
    }
}

private val DOC_TAG = Regex("""@(?:property|param)\s+(\w+)[ \t]+(.+)""")

internal fun propertyPath(prefix: String, name: String): String =
    if (prefix.isEmpty()) name else prefix + "." + name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

internal data class ConfigurationKey(
    val name: String,
    val type: String,
    val nullable: Boolean,
    val hasDefault: Boolean,
    val emptyBinding: Boolean = false,
    val enumValues: List<String> = emptyList(),
    val description: String? = null,
) {
    // PropertyBinder.defaultForMissing also accepts empty collections and constructible nested objects.
    val required: Boolean get() = !nullable && !hasDefault && !emptyBinding

    fun render(): String = buildString {
        append("{\"name\": ").append(json(name)).append(", \"type\": ").append(json(type))
        append(", \"required\": ").append(required)
        append(", \"nullable\": ").append(nullable)
        append(", \"hasDefault\": ").append(hasDefault)
        if (enumValues.isNotEmpty()) append(", \"enumValues\": ").append(enumValues.joinToString(", ", "[", "]", transform = ::json))
        if (!description.isNullOrBlank()) append(", \"description\": ").append(json(description))
        append('}')
    }
}
