---
description: Read and write JSON bodies, configure the Jackson mapper, and handle optional PATCH fields
---

# JSON requests and responses

To read a JSON request in a controller, annotate a data class parameter with `@RequestBody`. Return a data class instance from the handler to send a JSON response.

## Read JSON nodes {#json-nodes}

To read JSON without a data class, declare `@RequestBody body: ObjectNode` for an object or `@RequestBody body: ArrayNode` for an array. Both types are in `tools.jackson.databind.node`. Use `tools.jackson.databind.JsonNode` if the body can also be a scalar, such as a string or a number. Return the node directly to send it as JSON.

## Configure the JSON mapper {#json-mapper}

The default JSON mapper is Jackson 3's `JsonMapper` with the Kotlin module. It handles data class constructor defaults and nullable types. To customize it, register your own `JsonMapper` Vaxel.

```kotlin
@Configuration
class JsonConfig {
    @Vaxel
    fun jsonMapper(): JsonMapper = defaultJsonMapper().rebuild()
        .enable(SerializationFeature.INDENT_OUTPUT)
        .build()
}
```

If the declared list element or map value type has `@JsonTypeInfo`, the default codec writes a type ID for each value. A custom `JsonCodec` receives only the value.

## Distinguish a missing PATCH field from null {#patch-fields}

With `val avatarUrl: String? = null`, both a missing field and an explicit JSON `null` produce the same value. This DTO records whether Jackson called the setter for `avatarUrl`. Accept `@RequestBody patch: AvatarPatch` in the controller and call `patch.applyTo(currentAvatarUrl)` in the service.

```kotlin
import com.fasterxml.jackson.annotation.JsonSetter

class AvatarPatch {
    private var supplied = false
    private var replacement: String? = null

    @JsonSetter("avatarUrl")
    fun readAvatarUrl(value: String?) {
        supplied = true
        replacement = value
    }

    fun applyTo(current: String?): String? = if (supplied) replacement else current
}
```

```kotlin
@PatchMapping("/webhooks/{id}")
suspend fun updateAvatar(@PathVariable id: Long, @RequestBody patch: AvatarPatch) =
    webhooks.updateAvatar(id, patch)
```

| Request body | Binding result | Result for an existing value of `"old.png"` |
|---|---|---|
| `{}` | Setter skipped | Keep `"old.png"` |
| `{"avatarUrl":null}` | Setter receives `null` | Clear the value to `null` |
| `{"avatarUrl":"new.png"}` | Setter receives the new value | Replace with `"new.png"` |
