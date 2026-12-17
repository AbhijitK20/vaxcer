package org.vaxcer.ksp

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter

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
            val type = parameter.type.resolve().configurationType()
            val (nested, nestedPath) = type.element(path)
            val enums = if (nested?.classKind == ClassKind.ENUM_CLASS) {
                nested.declarations.filterIsInstance<KSClassDeclaration>()
                    .filter { it.classKind == ClassKind.ENUM_ENTRY }.map { it.simpleName.asString() }.toList()
            } else emptyList()
            val objectType = nested?.takeIf { it.classKind == ClassKind.CLASS && !it.isScalar() }
            val emptyObject = objectType?.primaryConstructor?.parameters?.all { it.hasDefault || it.type.resolve().configurationType().nullable } == true
            keys += ConfigurationKey(
                path, type.label(), type.nullable, parameter.hasDefault,
                emptyBinding = path != nestedPath || emptyObject,
                enumValues = enums,
                description = docs[name]?.takeIf { it.isNotBlank() } ?: tags[name],
            )
            if (objectType != null) collect(objectType, nestedPath, parents + ownerName, keys)
        }
    }

    private fun KSClassDeclaration.isScalar(): Boolean {
        val name = qualifiedName?.asString() ?: return true
        return name.startsWith("kotlin.") || name.startsWith("java.") || name == "org.vaxcer.core.convert.DataSize"
    }
}

/** Expand aliases before computing the type label, optionality and nested keys. */
internal fun KSType.configurationType(bindings: Map<KSTypeParameter, ConfigurationType> = emptyMap()): ConfigurationType {
    val arguments = arguments.map { it.type?.resolve()?.configurationType(bindings) ?: ConfigurationType("*") }
    val expanded = when (val declaration = declaration) {
        is KSTypeAlias -> declaration.type.resolve().configurationType(bindings + declaration.typeParameters.zip(arguments))
        is KSTypeParameter -> bindings[declaration] ?: ConfigurationType(declaration.simpleName.asString())
        else -> ConfigurationType(declaration.qualifiedName?.asString() ?: toString(), declaration as? KSClassDeclaration, arguments)
    }
    return if (isMarkedNullable) expanded.copy(nullable = true) else expanded
}

internal data class ConfigurationType(
    val name: String,
    val declaration: KSClassDeclaration? = null,
    val arguments: List<ConfigurationType> = emptyList(),
    val nullable: Boolean = false,
) {
    /** Add a placeholder for each list index or map key on the way to a nested property. */
    fun element(path: String): Pair<KSClassDeclaration?, String> {
        val suffix = when (name) {
            "kotlin.collections.Map", "kotlin.collections.MutableMap" -> ".*"
            in COLLECTIONS, "kotlin.collections.Set", "kotlin.collections.MutableSet", "kotlin.collections.MutableList",
            "kotlin.collections.MutableCollection", "kotlin.collections.MutableIterable" -> "[]"
            else -> return declaration to path
        }
        val value = arguments.lastOrNull() ?: return declaration to path
        return value.element(path + suffix)
    }

    fun label(): String {
        if (arguments.isEmpty()) return name
        return name + arguments.joinToString(", ", "<", ">") { it.label() + if (it.nullable) "?" else "" }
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
