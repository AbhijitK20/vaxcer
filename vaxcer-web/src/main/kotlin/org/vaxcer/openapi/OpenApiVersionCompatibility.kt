package org.vaxcer.openapi

import java.net.URI

internal data class OpenApiCompatibilityResult(val document: Map<String, Any?>, val omitted: List<String>)

/** Adapts the local document and reports JSON Pointers to 3.2 features. External references are never loaded. */
internal fun forOpenApi31(document: Map<String, Any?>): OpenApiCompatibilityResult =
    OpenApi31Writer(document).write()

private enum class OpenApiObject(val group: String? = null) {
    DOCUMENT, COMPONENTS, PATH_ITEM("pathItems"), OPERATION, CALLBACK("callbacks"), PARAMETER("parameters"),
    HEADER("headers"), REQUEST_BODY("requestBodies"), RESPONSE("responses"), MEDIA_TYPE, ENCODING, EXAMPLE("examples"),
    LINK("links"), SERVER, TAG, SECURITY_SCHEME("securitySchemes"), FLOWS, SECURITY_REQUIREMENT,
    SCHEMA("schemas"), DISCRIMINATOR, XML,
}

private class OpenApi31Writer(private val document: Map<String, Any?>) {
    private val omitted = sortedSetOf<String>()
    private val schemes = document["components"].asObject()?.get("securitySchemes").asObject().orEmpty()
    private val externalSchemes = linkedMapOf<String, String>()
    private val expandingMedia = mutableSetOf<String>()

    private val removedOperationIds = mutableSetOf<String>()
    private val remainingOperationIds = mutableSetOf<String>()
    private val parameterIndices = mutableMapOf<String, Int?>()
    private val extraComponents = mutableMapOf<String, MutableMap<String, Any?>>()
    private val retained = mutableMapOf<Pair<OpenApiObject, String>, String>()
    private val pendingReferences = ArrayDeque<() -> Unit>()
    private val pendingLinks = ArrayDeque<() -> Unit>()
    private lateinit var output: MutableMap<String, Any?>

    fun write(): OpenApiCompatibilityResult {
        output = convert(OpenApiObject.DOCUMENT, document, "").toMutableMap()
        // Link targets can be declared later. Retaining a referenced target can discover more links and references.
        if (omitted.isNotEmpty()) {
            while (pendingLinks.isNotEmpty() || pendingReferences.isNotEmpty()) {
                while (pendingLinks.isNotEmpty()) pendingLinks.removeFirst().invoke()
                pendingReferences.removeFirstOrNull()?.invoke()
            }
        }
        if (extraComponents.isNotEmpty()) {
            val components = output["components"].asObject().orEmpty().toMutableMap()
            extraComponents.forEach { (group, entries) -> components[group] = components[group].asObject().orEmpty() + entries }
            output["components"] = components
        }
        return OpenApiCompatibilityResult(output, omitted.toList())
    }

    private fun putComponent(kind: OpenApiObject, name: String, value: Any?) {
        extraComponents.getOrPut(requireNotNull(kind.group)) { linkedMapOf() }[name] = value
    }

    private fun convert(
        kind: OpenApiObject, obj: Map<String, Any?>, path: String, documentScope: Boolean = true,
    ): Map<String, Any?> {
        val result = obj.toMutableMap()
        val schemaId = obj["\$id"]
        val rootScope = documentScope && (kind != OpenApiObject.SCHEMA || schemaId == null || schemaId == "" || schemaId == "#")
        fun omit(vararg keys: String) {
            for (key in keys) if (key in result) {
                result.remove(key)
                omitted += pointer(path, key)
            }
        }

        fun child(key: String, type: OpenApiObject) {
            obj[key].asObject()?.let { result[key] = convert(type, it, pointer(path, key), rootScope) }
        }

        fun values(key: String, type: OpenApiObject, include: (String) -> Boolean = { true }) {
            val prefix = pointer(path, key)
            fun item(value: Any?, location: String): Any? {
                val entry = value.asObject() ?: return value
                if (type == OpenApiObject.PARAMETER && resolve(entry)?.get("in") == "querystring") {
                    omitted += pointer(location, if ("\$ref" in entry) "\$ref" else "in")
                    return Dropped
                }
                return convert(type, entry, location, rootScope)
            }
            val value = obj[key]
            when (value) {
                is Map<*, *> -> {
                    val converted = linkedMapOf<String, Any?>()
                    for ((name, entry) in value.asObject().orEmpty()) {
                        val location = pointer(prefix, name)
                        val updated = if (include(name)) item(entry, location) else entry
                        if (updated === Dropped) continue
                        if (kind == OpenApiObject.DOCUMENT && key == "paths" && updated.asObject()?.isEmpty() == true &&
                            entry.asObject()?.keys?.any { it == "query" || it == "additionalOperations" } == true) continue
                        converted[name] = updated
                        if (type == OpenApiObject.LINK) pendingLinks.add {
                            val link = entry.asObject() ?: return@add
                            val target = resolve(link) ?: return@add
                            val field = removedLinkTarget(target) ?: return@add
                            converted.remove(name)
                            omitted += pointer(location, if ("\$ref" in link) "\$ref" else field)
                        }
                    }
                    result[key] = converted
                }
                is List<*> -> result[key] = buildList {
                    value.forEachIndexed { i, entry ->
                        val location = "$prefix/$i"
                        val updated = item(entry, location)
                        if (updated === Dropped) parameterIndices[location] = null
                        else {
                            if (i != size) parameterIndices[location] = size
                            add(updated)
                        }
                    }
                }
            }
        }

        // A Reference Object already permits summary and description in 3.1. Schema and Path Item
        // Objects give $ref different semantics, and 3.1 Content Objects require inline Media Types.
        if ("\$ref" in obj && kind != OpenApiObject.SCHEMA && kind != OpenApiObject.PATH_ITEM) {
            if (kind == OpenApiObject.MEDIA_TYPE) {
                omitted += pointer(path, "\$ref")
                val ref = obj["\$ref"] as? String ?: return emptyMap()
                if (!expandingMedia.add(ref)) return emptyMap()
                try {
                    return resolve(obj)?.let { convert(kind, it, path) } ?: emptyMap()
                } finally {
                    expandingMedia.remove(ref)
                }
            }
            updateReference(kind, result, "\$ref", path)
            return result
        }

        when (kind) {
            OpenApiObject.DOCUMENT -> {
                omit("\$self")
                child("components", OpenApiObject.COMPONENTS)
                values("paths", OpenApiObject.PATH_ITEM) { it.startsWith("/") }
                values("webhooks", OpenApiObject.PATH_ITEM)
                values("tags", OpenApiObject.TAG)
                values("servers", OpenApiObject.SERVER)
                values("security", OpenApiObject.SECURITY_REQUIREMENT)
            }
            OpenApiObject.COMPONENTS -> {
                omit("mediaTypes")
                values("schemas", OpenApiObject.SCHEMA)
                values("responses", OpenApiObject.RESPONSE)
                values("parameters", OpenApiObject.PARAMETER)
                values("examples", OpenApiObject.EXAMPLE)
                values("requestBodies", OpenApiObject.REQUEST_BODY)
                values("headers", OpenApiObject.HEADER)
                values("securitySchemes", OpenApiObject.SECURITY_SCHEME)
                values("links", OpenApiObject.LINK)
                values("callbacks", OpenApiObject.CALLBACK)
                values("pathItems", OpenApiObject.PATH_ITEM)
            }
            OpenApiObject.PATH_ITEM -> {
                updateReference(kind, result, "\$ref", path)
                obj["query"].asObject()?.let(::removedOperation)
                obj["additionalOperations"].asObject()?.values?.forEach { it.asObject()?.let(::removedOperation) }
                omit("query", "additionalOperations")
                for (method in listOf("get", "put", "post", "delete", "options", "head", "patch", "trace")) {
                    child(method, OpenApiObject.OPERATION)
                }
                values("parameters", OpenApiObject.PARAMETER)
                values("servers", OpenApiObject.SERVER)
            }
            OpenApiObject.OPERATION -> {
                (obj["operationId"] as? String)?.let(remainingOperationIds::add)
                values("parameters", OpenApiObject.PARAMETER)
                child("requestBody", OpenApiObject.REQUEST_BODY)
                values("responses", OpenApiObject.RESPONSE) { !it.startsWith("x-") }
                values("callbacks", OpenApiObject.CALLBACK)
                values("servers", OpenApiObject.SERVER)
                values("security", OpenApiObject.SECURITY_REQUIREMENT)
            }
            OpenApiObject.CALLBACK -> obj.keys.filterNot { it.startsWith("x-") }.forEach { child(it, OpenApiObject.PATH_ITEM) }
            OpenApiObject.REQUEST_BODY -> values("content", OpenApiObject.MEDIA_TYPE)
            OpenApiObject.RESPONSE -> {
                if ("description" !in obj) {
                    result["description"] = obj["summary"] as? String ?: ""
                    if ("summary" !in obj) omitted += pointer(path, "description")
                }
                omit("summary")
                values("headers", OpenApiObject.HEADER)
                values("content", OpenApiObject.MEDIA_TYPE)
                values("links", OpenApiObject.LINK)
            }
            OpenApiObject.PARAMETER, OpenApiObject.HEADER -> {
                if (obj["in"] == "cookie" && obj["style"] == "cookie") omit("style")
                if (obj["in"] in listOf("path", "cookie")) omit("allowReserved")
                if ("content" in obj) omit("example", "examples") else values("examples", OpenApiObject.EXAMPLE)
                child("schema", OpenApiObject.SCHEMA)
                values("content", OpenApiObject.MEDIA_TYPE)
            }
            OpenApiObject.MEDIA_TYPE -> {
                omit("itemSchema", "itemEncoding", "prefixEncoding")
                child("schema", OpenApiObject.SCHEMA)
                values("examples", OpenApiObject.EXAMPLE)
                values("encoding", OpenApiObject.ENCODING)
            }
            OpenApiObject.ENCODING -> {
                omit("encoding", "itemEncoding", "prefixEncoding")
                values("headers", OpenApiObject.HEADER)
            }
            OpenApiObject.EXAMPLE -> omit("dataValue", "serializedValue")
            OpenApiObject.LINK -> child("server", OpenApiObject.SERVER)
            OpenApiObject.SERVER -> omit("name")
            OpenApiObject.TAG -> omit("summary", "parent", "kind")
            OpenApiObject.SECURITY_SCHEME -> {
                omit("deprecated", "oauth2MetadataUrl")
                child("flows", OpenApiObject.FLOWS)
            }
            OpenApiObject.FLOWS -> omit("deviceAuthorization")
            OpenApiObject.SECURITY_REQUIREMENT -> {
                // Use a named reference so removing URI syntax never makes a protected operation public.
                for ((uri, scopes) in obj) if (uri !in schemes && runCatching { URI(uri) }.isSuccess) {
                    val name = externalSchemes.getOrPut(uri) {
                        val alias = generateSequence(externalSchemes.size + 1) { it + 1 }.map { "externalSecurity$it" }
                            .first { it !in schemes && it !in externalSchemes.values }
                        val reference = mapOf("\$ref" to uri)
                        putComponent(OpenApiObject.SECURITY_SCHEME, alias,
                            convert(OpenApiObject.SECURITY_SCHEME, reference, "/components/securitySchemes/$alias"))
                        alias
                    }
                    omit(uri)
                    result[name] = scopes
                }
            }
            OpenApiObject.SCHEMA -> {
                // OAS permits arbitrary JSON Schema dialects. Their keywords are defined by that dialect.
                val dialect = obj["\$schema"] ?: document["jsonSchemaDialect"]
                if (dialect is String && !dialect.startsWith("https://spec.openapis.org/oas/3.1/dialect/")) return obj
                if (rootScope) {
                    updateReference(kind, result, "\$ref", path)
                    updateReference(kind, result, "\$dynamicRef", path)
                }
                child("xml", OpenApiObject.XML)
                child("discriminator", OpenApiObject.DISCRIMINATOR)
                for (key in listOf("items", "contains", "additionalProperties", "unevaluatedItems", "unevaluatedProperties",
                    "propertyNames", "if", "then", "else", "not", "contentSchema")) child(key, kind)
                for (key in listOf("properties", "patternProperties", "\$defs", "definitions", "dependentSchemas",
                    "prefixItems", "oneOf", "anyOf", "allOf")) values(key, kind)
            }
            OpenApiObject.DISCRIMINATOR -> {
                omit("defaultMapping")
                obj["mapping"].asObject()?.let { entries ->
                    val mapping = entries.toMutableMap()
                    result["mapping"] = mapping
                    if (rootScope) for (name in mapping.keys) updateReference(OpenApiObject.SCHEMA, mapping, name, pointer(path, "mapping"))
                }
            }
            OpenApiObject.XML -> omit("nodeType")
        }
        return result
    }

    private fun removedOperation(operation: Map<String, Any?>) {
        (operation["operationId"] as? String)?.let(removedOperationIds::add)
        for (callback in operation["callbacks"].asObject().orEmpty().values) {
            for ((expression, item) in callback.asObject().orEmpty()) {
                if (expression.startsWith("x-")) continue
                val pathItem = item.asObject() ?: continue
                for (method in listOf("get", "put", "post", "delete", "options", "head", "patch", "trace", "query")) {
                    pathItem[method].asObject()?.let(::removedOperation)
                }
                pathItem["additionalOperations"].asObject()?.values?.forEach { it.asObject()?.let(::removedOperation) }
            }
        }
    }

    private fun removedLinkTarget(link: Map<String, Any?>): String? {
        val id = link["operationId"] as? String
        if (id in removedOperationIds && id !in remainingOperationIds) return "operationId"
        val path = localPointer(link["operationRef"]) ?: return null
        return if (targetAt(document, path) != null && projectedPointer(path) == null) "operationRef" else null
    }

    /** Keeps references to objects removed with a 3.2-only ancestor, including recursive schemas. */
    private fun updateReference(kind: OpenApiObject, obj: MutableMap<String, Any?>, key: String, location: String) {
        val path = localPointer(obj[key]) ?: return
        val group = kind.group ?: return
        pendingReferences.add {
            val target = targetAt(document, path) ?: return@add
            val projected = projectedPointer(path)
            if (projected == path) return@add
            if (kind == OpenApiObject.LINK && resolve(obj)?.let(::removedLinkTarget) != null) return@add
            if (projected != null) {
                obj[key] = URI(null, null, projected).toASCIIString()
            } else {
                val identity = kind to path
                val saved = retained[identity]
                if (saved != null) obj[key] = saved
                else {
                    val existing = output["components"].asObject()?.get(group).asObject().orEmpty()
                    val name = generateSequence(retained.size + 1) { it + 1 }.map { "retained$it" }
                        .first { it !in existing && it !in extraComponents[group].orEmpty() }
                    val savedPath = "/components/$group/$name"
                    retained[identity] = "#$savedPath"
                    obj[key] = "#$savedPath"
                    putComponent(kind, name, target.asObject()?.let { convert(kind, it, savedPath) } ?: target)
                }
            }
            omitted += pointer(location, key)
        }
    }

    private fun projectedPointer(path: String): String? {
        var original = ""
        val shifted = buildString {
            for (token in path.drop(1).split('/')) {
                original += "/$token"
                append('/')
                if (original in parameterIndices) append(parameterIndices[original] ?: return null) else append(token)
            }
        }
        return shifted.takeIf { targetAt(output, it) != null }
    }

    /** Resolves chains of local JSON Pointers. A reference cycle has no inline value. */
    private fun resolve(start: Map<String, Any?>): Map<String, Any?>? {
        var value = start
        val seen = mutableSetOf<String>()
        while ("\$ref" in value) {
            val path = localPointer(value["\$ref"]) ?: return null
            if (!seen.add(path)) return null
            value = targetAt(document, path).asObject() ?: return null
        }
        return value
    }

    private object Dropped
}

private fun localPointer(ref: Any?): String? {
    if (ref !is String || !ref.startsWith('#')) return null
    return runCatching { URI(ref).fragment }.getOrNull()?.takeIf { it.startsWith('/') }
}

private fun targetAt(root: Map<String, Any?>, path: String): Any? {
    var target: Any? = root
    for (token in path.drop(1).split('/')) {
        val key = token.replace("~1", "/").replace("~0", "~")
        target = when (target) {
            is Map<*, *> -> target[key]
            is List<*> -> key.toIntOrNull()?.let(target::getOrNull)
            else -> return null
        }
    }
    return target
}

@Suppress("UNCHECKED_CAST")
private fun Any?.asObject(): Map<String, Any?>? = this as? Map<String, Any?>

private fun pointer(path: String, key: String): String = "$path/${key.replace("~", "~0").replace("/", "~1")}"
