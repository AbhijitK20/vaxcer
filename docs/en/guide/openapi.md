---
description: Generate an OpenAPI 3.1 or 3.2 document from routes or serve an existing JSON contract, and view it in Swagger UI
---

# OpenAPI documents

To serve an OpenAPI document of the registered routes, turn on `vaxcer.openapi.enabled` in `profile.toml`. No additional dependency is needed. vaxcer generates the document once, when the application starts.

Set `spec-version` to `"3.1.0"` (the default), `"3.2.0"`, or `"3.2.1"`. Both 3.2 versions support the same features. Use `version` for your application's API version.

```toml
[vaxcer.openapi]
enabled = true
spec-version = "3.2.1"
title = "Orders API"
version = "1.4.0"
servers = ["https://api.example.com"]
exclude-paths = ["/health", "/health/live", "/health/ready", "/metrics"]
ui = true
```

The document from `GET /openapi.json` has `"3.2.1"` in `openapi` and `"1.4.0"` in `info.version`. To view Swagger UI, open `/swagger-ui` in a browser.

List each registered path pattern exactly as written in `exclude-paths`. Specify `/health` and `/health/live` separately. A match removes all HTTP methods for that path from the document, but the route still serves requests. The document path and the UI path are excluded automatically.

A 3.1.0 document does not contain 3.2-only entries such as `QUERY` routes. When the application starts, vaxcer logs the omitted locations in one `WARN` message. To include these entries, set `spec-version` to `"3.2.0"` or `"3.2.1"`.

## Serve an existing JSON contract

Put the JSON document in `src/main/resources/contracts/orders.json` and set its classpath location in `profile.toml`.

```toml
[vaxcer.openapi]
enabled = true
source = "classpath:/contracts/orders.json"
path = "/v3/api-docs"
ui = true
```

`GET /v3/api-docs` returns the file unchanged with `Content-Type: application/json`. Swagger UI loads the same URL. Settings such as `title`, `version`, `spec-version`, and `exclude-paths` do not apply to this file, and neither do [document customizers](./openapi-customization). Edit the JSON file to change the published paths, API title, version, servers, or security schemes.

Clients resolve relative references. For example, if a 3.2 document has no `$self`, a `"$ref": "orders-path.json"` under `paths` resolves to `/v3/orders-path.json`. If the document sets `$self`, clients use that URI as the base. Serve the referenced file where clients will look for it. [OpenAPI base URI rules](https://spec.openapis.org/oas/v3.2.1.html#establishing-the-base-uri)

The application does not start if the file is missing or does not contain a single JSON object. For a native image, register the resource in the application's [metadata](./native-image).

## What the document contains

| Source | Document content |
|---|---|
| `@PathVariable`, `@RequestParam`, `@RequestHeader`, `@CookieValue`, and unannotated scalar parameters | Path parameters are always required. Other scalar parameters are required if they have no default and their type is non-nullable. |
| `@RequestBody` | Objects use JSON, strings use plain text, and byte arrays use binary. A `Flow<T>` of objects uses NDJSON. With [`@Consumes`](./formats#request-body), the generator lists each declared media type with the request body schema. |
| `@FormField` | A `multipart/form-data` schema if a field is a file, otherwise `application/x-www-form-urlencoded` |
| Return type | The generator infers the response schema from `T` in `ResponseEntity<T>`, `Flow<T>`, and similar types. `@ResponseStatus` sets the status. The generator skips body inference for HEAD and for 1xx, 204, 205, and 304 responses. |
| Data classes | `components.schemas` reflects `@SerialName`, `@Transient`, nullability, enums, and generic type arguments. |

### Required fields and validation constraints

List and set parameters in the query or headers, and collection form fields, are optional. If you add `@NotEmpty` or `@Size(min = 1)` to `@RequestParam tags: List<String>`, the document marks it as required. A `List<String>?` parameter receives `null` when omitted, so it stays optional even with `@Size(min = 1)`.

In a `@Serializable` DTO, a field without a default is required. This includes nullable fields. If callers can omit the field, add `= null`. A property with `@Required` is required even if it has a default.

From the Jakarta Validation constraints on DTO properties and handler parameters, the document includes numeric bounds and signs, `@Size` for strings, arrays, and maps, and simple `@Pattern` expressions. [Add the others in Kotlin](./openapi-customization#document-customizers), such as a `@Pattern` that has flags or a different meaning in Java and JSON Schema, and constraints outside the default group.

### JSON types

For [JSON trees](./json#json-nodes), `JsonObject` describes an object with arbitrary keys and `JsonArray` describes an array. `JsonPrimitive` accepts a string, number, boolean, or null. `JsonElement` accepts any JSON value. A `ByteArray` property in a JSON object is an array of integers.

A sealed `@Serializable` type is described with `oneOf` and `discriminator` if the generator can resolve its discriminator property and subtype names.

### Streams and media types

The default [streaming format](./streaming#responses) comes first. For `Flow<String>` and `Flow<ByteArray>`, the document also lists a JSON array, SSE, and NDJSON. For other object streams, the JSON array is the default. For `Flow<ServerSentEvent<T>>`, it lists only SSE. In 3.2, `itemSchema` describes each NDJSON item and each SSE event.

With [`@Produces`](./formats), the document lists only the declared media types. If the handler sets a fixed `Content-Type` on a `ResponseEntity`, specify the actual response format in [the `content` of `@ApiResponse`](./openapi-customization#annotations).

### Tags and operationId

The controller name is the tag and `Controller.function` is the `operationId`. If IDs collide, the second operation gets a number, as in `Controller.function_1`. For lambda routes, only path variables are documented automatically. In a 3.2 document, a `QUERY` route appears under `query` and a `CONNECT` route under `additionalOperations.CONNECT`.

## Customize the generated document

- <span id="descriptions-and-examples"></span>[Add descriptions and response examples to a controller](./openapi-customization#annotations)
- <span id="reuse-a-schema-for-a-request-and-response"></span>[Reference a shared schema in a request and response](./openapi-customization#schema-references)
- <span id="edit-the-generated-document-in-kotlin"></span>[Edit document fields in Kotlin](./openapi-customization#document-customizers)

## Security schemes

With the [security module](./security) enabled (`vaxcer.security.enabled = true`), the generated document declares a JWT bearer scheme.

- `components.securitySchemes.bearerAuth` declares a `type: http`, `scheme: bearer` scheme, and the document requires it everywhere.
- A route with a `PUBLIC` policy in `vaxcer.security.routes` or `@AccessPolicy` gets `security: []`, which marks it as callable without authentication.
- Other routes list 401 and 403 responses.

If a gateway in front of the application authenticates requests, turn on `bearer-auth` without the security module to add the scheme. The generator does not read `PUBLIC` policies in this case, so every operation requires the scheme.

```toml
[vaxcer.openapi]
bearer-auth = true    # false leaves the scheme out even with the security module enabled
```

## Limitations

- To generate the document in a native image, apply [KSP](./ksp). Without KSP, you must register reflection metadata for controllers and their parameter and return types yourself.
- If a document customizer adds external references that depend on the 3.2 `$self`, they resolve to another location in a 3.1 document. Use absolute URIs or set the URI for each version. An external media type reference leaves only the media type name, without a schema, in a 3.1 document.
- For a controller function with parameters, the document lists a 400 response alongside the normal response. Describe error body schemas with `@ApiResponse`.
- Swagger UI loads its scripts from the jsDelivr CDN. If the CDN is unreachable, read the JSON document directly at the configured `vaxcer.openapi.path`.
- With the security module enabled, set an [access policy](./security) for the document path and the UI path too. Decide whether to expose the document in production.
- If one method and path have handlers for several [API versions](./controllers#api-versioning), the document contains only one. The generator selects the handler of `vaxcer.server.api-version.default-version`, then the handler without `@ApiVersion`, then the handler of the highest version. It compares versions by the numbers between dots. The operation of a versioned handler also lists the header or query parameter that carries the version.
