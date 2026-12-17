package org.vaxcer.core.env

import org.slf4j.LoggerFactory
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.json.JsonFactory
import java.io.IOException
import java.io.InputStream

/** Read only key names from framework and application metadata. No application classes need to load. */
internal object ConfigurationMetadata {
    private const val PATH = "META-INF/vaxcer/configuration-metadata.json"
    private val log = LoggerFactory.getLogger(ConfigurationMetadata::class.java)
    private val json = JsonFactory()

    fun load(loader: ClassLoader): ConfigurationKeys {
        val names = mutableSetOf<String>()
        try {
            for (url in loader.getResources(PATH)) {
                try {
                    names.addAll(url.openStream().use(::read))
                } catch (_: Exception) {
                    // Parser messages and resource URLs can include sensitive text.
                    log.warn("Skipping an unreadable {} resource", PATH)
                }
            }
        } catch (_: IOException) {
            log.warn("Could not locate {} resources", PATH)
        }
        return ConfigurationKeys(names)
    }

    internal fun read(input: InputStream): List<String> = json.createParser(ObjectReadContext.empty(), input).use { parser ->
        val names = mutableListOf<String>()
        var supported = false
        require(parser.nextToken() == JsonToken.START_OBJECT)
        while (true) {
            val field = parser.nextName() ?: break
            val token = parser.nextToken()
            when {
                field == "version" && token == JsonToken.VALUE_NUMBER_INT -> supported = parser.intValue == 1
                field == "properties" && token == JsonToken.START_ARRAY -> {
                    while (parser.nextToken() == JsonToken.START_OBJECT) {
                        parser.readName()?.let(names::add)
                    }
                    require(parser.currentToken() == JsonToken.END_ARRAY)
                }
            }
            parser.skipChildren()
        }
        if (supported) names else emptyList()
    }

    private fun JsonParser.readName(): String? {
        var name: String? = null
        while (true) {
            val field = nextName() ?: break
            if (nextToken() == JsonToken.VALUE_STRING && field == "name") name = string
            skipChildren()
        }
        return name
    }
}
