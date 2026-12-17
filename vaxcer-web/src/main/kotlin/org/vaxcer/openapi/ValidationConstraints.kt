package org.vaxcer.openapi

import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Negative
import jakarta.validation.constraints.NegativeOrZero
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero
import jakarta.validation.constraints.Size
import jakarta.validation.groups.Default
import kotlin.reflect.KClass

/** Missing collection parameters reach executable validation as an empty collection or as null. */
internal fun requiresCollectionInput(annotations: List<Annotation>, missingIsNull: Boolean): Boolean = annotations.any {
    if (it.annotationClass.java.packageName != "jakarta.validation.constraints") return@any false
    when (it) {
        is NotEmpty -> defaultGroup(it.groups)
        is Size -> !missingIsNull && it.min > 0 && defaultGroup(it.groups)
        is NotNull -> missingIsNull && defaultGroup(it.groups)
        else -> false
    }
}

private fun defaultGroup(groups: Array<KClass<*>>) = groups.isEmpty() || Default::class in groups

internal fun withValidationConstraints(schema: Map<String, Any?>, annotations: List<Annotation>): Map<String, Any?> {
    // Applications can use OpenAPI without putting Jakarta Validation on their runtime classpath.
    val constraints = annotations.filter { it.annotationClass.java.packageName == "jakarta.validation.constraints" }
    if (constraints.isEmpty()) return schema
    val keywords = constraints.mapNotNull { validationKeywords(it, schema) }.distinct()
    if (keywords.isEmpty()) return schema
    val keys = keywords.flatMap { it.keys }
    return if (keys.size == keys.distinct().size) schema + keywords.fold(emptyMap<String, Any>()) { all, part -> all + part }
        else schema + ("allOf" to keywords)
}

private fun validationKeywords(constraint: Annotation, schema: Map<String, Any?>): Map<String, Any>? {
    val type = schema["type"]
    fun numeric(key: String, value: Number, groups: Array<KClass<*>>) =
        if ((type == "number" || type == "integer") && defaultGroup(groups)) mapOf(key to value) else null

    return when (constraint) {
        is Min -> numeric("minimum", constraint.value, constraint.groups)
        is Max -> numeric("maximum", constraint.value, constraint.groups)
        is DecimalMin -> numeric(if (constraint.inclusive) "minimum" else "exclusiveMinimum", constraint.value.toBigDecimal(), constraint.groups)
        is DecimalMax -> numeric(if (constraint.inclusive) "maximum" else "exclusiveMaximum", constraint.value.toBigDecimal(), constraint.groups)
        is Positive -> numeric("exclusiveMinimum", 0, constraint.groups)
        is PositiveOrZero -> numeric("minimum", 0, constraint.groups)
        is Negative -> numeric("exclusiveMaximum", 0, constraint.groups)
        is NegativeOrZero -> numeric("maximum", 0, constraint.groups)
        is Size -> {
            if (!defaultGroup(constraint.groups) || "contentEncoding" in schema) return null
            val suffix = when (type) {
                "string" -> "Length"
                "array" -> "Items"
                "object" -> "Properties"
                else -> return null
            }
            buildMap {
                if (constraint.min > 0) put("min$suffix", constraint.min)
                if (constraint.max < Int.MAX_VALUE) put("max$suffix", constraint.max)
            }
        }
        is Pattern -> {
            val regexp = constraint.regexp
            if (type != "string" || !defaultGroup(constraint.groups) || constraint.flags.isNotEmpty() || !portablePattern.matches(regexp)) return null
            // Jakarta matches the entire input. JSON Schema searches for a matching substring.
            mapOf("pattern" to "^(?:$regexp)(?![\\s\\S])")
        }
        else -> null
    }
}

// Plain text, ASCII character classes, alternation, and simple quantifiers work in Java and ECMAScript.
private val portablePattern = Regex("""(?:[A-Za-z0-9 _:\-/|^$]|\[(?:\^)?[A-Za-z0-9 _:\-/]+\]|\{[0-9]+(?:,[0-9]*)?\}|[?*+](?![?*+]))+""")
