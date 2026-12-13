---
description: Generate Vaxel definitions, handler calls, and native image metadata with KSP
---

# KSP code generation

Apply `vaxcer-ksp` to generate Vaxel registration and handler invocation code at compile time. It also generates reflection metadata for native images.

| Generated output | Purpose |
|---|---|
| Vaxel definitions | Register Vaxels. When the generated code can call a constructor directly, it creates the Vaxel without reflection |
| Handler calls | Call handler functions directly without going through `Method.invoke` |
| Native image metadata | Supplies reflection metadata for a [native image build](./native-image) |
| SQL repository implementations | Bind named arguments for `@Select` methods and return a single result, a list, or a `Flow`. [SQL repositories](./data/sql-repositories) |

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.15"
}

kotlin { jvmToolchain(25) }

dependencies {
    implementation("io.github.vaxcer:vaxcer:1.5.0")
    ksp("io.github.vaxcer:vaxcer-ksp:1.5.0")
}
```

Add the Gradle configuration and start the application. You can keep your existing application code. The example log shows 12 Vaxel definitions loaded and all eight handlers using generated calls.

```text
Using 12 generated Vaxel definitions; skipping classpath scanning
Registered 8 handlers, 8 with generated invokers
```

## Compile-time validation {#validation}

KSP reports the source location and fails the build for the following declarations.

- A controller binds a `@PathVariable` that does not occur in the combined class and method path. For example, use `@PathVariable("id") userId: Long` for a parameter named `userId` on `/users/{id}`. A controller may omit unused variables.
- Two unconditional controller handlers in the same module and package register the same HTTP method and path. Renaming a path variable does not change the route. The error points to both declarations.
- A controller or HTTP client uses a `method` name in `@RequestMapping` that does not match any `HttpMethod` entry. Matching is case-insensitive. For example, `"get"` is valid and `"GEET"` is invalid.
- An [HTTP client](./http-client) method has no mapping or more than one mapping. Each method must specify exactly one HTTP method, bind all path variables, and declare at most one `@RequestBody`.

Each application can scan different packages. The runtime checks for collisions across packages and modules when the application registers its routes. It also checks routes that depend on profiles or properties and routes registered in code.

## Rules

- KSP reports a compile error if a [SQL repository](./data/sql-repositories) query has an unbound named parameter or an unused argument. Names that depend on the database dialect are checked when the container creates the repository.
- Vaxel registration conditions, `@Value`, configuration binding, and dependency selection follow the same rules with generated code and reflection.
- Apply KSP to each module that contains components. If vaxcer finds generated Vaxel definitions in the scanned packages, it skips classpath scanning.
- If KSP cannot generate a direct constructor or handler call, vaxcer uses reflection for that Vaxel or handler. Run the KSP task with Gradle's `--info` option to see the reason in the build log.
  - vaxcer uses reflection for a `private` or `protected` constructor, a constructor with default parameters or a `vararg` parameter, or a class with several constructors and no primary constructor.
  - If a constructor or `@Vaxel` factory takes a Vaxel with a concrete type argument, such as `Store<Order>`, the generated definition registers the component through reflection. The container looks up candidates by `Store`. If you register stores for different type arguments, use `@Qualifier` to select one by its Vaxel name. `List<Store<Order>>` receives only the Vaxels whose class declaration implements `Store<Order>`. The container does not create candidates with other type arguments for that list. If a `@Vaxel` factory returns a generic type, such as `Store<Order>`, the container checks the class of the object that it creates. The container also checks the type arguments of a Vaxel that `@Qualifier` selects. Without `@Qualifier`, container initialization fails if a candidate class keeps a type parameter, such as `MemoryStore<T>`.
  - vaxcer invokes a handler through reflection if it is `private` or `protected`, uses a type variable or `vararg`, or has four or more parameters with default values.
  - A handler with a default parameter also uses reflection if its controller declares or inherits another function with the same name, even when that function has no route annotation.

## Read configuration keys in a tool {#configuration-metadata}

`vaxcer-ksp` generates `META-INF/vaxcer/configuration-metadata.json` in each module that declares `@ConfigurationProperties`. Framework modules provide their built-in settings at the same path. Call `classLoader.getResources("META-INF/vaxcer/configuration-metadata.json")` and read the `properties` arrays from all modules.

```kotlin
@ConfigurationProperties("payment")
data class PaymentProperties(
    val apiUrl: String,
    val retry: Retry = Retry(),
) {
    data class Retry(val maxAttempts: Int = 3)
}
```

Two entries from this class show how to distinguish a required key from one with a default.

```json
{
  "version": 1,
  "properties": [
    {"name": "payment.api-url", "type": "kotlin.String", "required": true, "nullable": false, "hasDefault": false},
    {"name": "payment.retry.max-attempts", "type": "kotlin.Int", "required": false, "nullable": false, "hasDefault": true}
  ]
}
```

- `required` indicates whether the binder needs the key when binding its containing object. It is `false` for nullable parameters and parameters with defaults. The binder also accepts missing collections, maps, and nested objects whose constructor parameters are all nullable or have defaults.
- `nullable` indicates whether the parameter accepts `null`. `hasDefault` indicates the presence of a default. The generator does not execute default expressions or record values from configuration files or environment variables.
- In `name`, `[]` represents a collection element and `.*` represents a map key. For example, `servers[].host` describes paths such as `servers[0].host`. The `type` field includes type arguments. For enums, `enumValues` lists the constant names. When KSP exposes property KDoc or a class `@property` or `@param` tag, `description` contains that text.
- Read only files with a supported `version`. Ignore unknown optional fields added within a version. Changes to the meaning or structure of existing fields require a new version.

## vaxcer.di.mode

| Value | Behavior |
|---|---|
| `auto` (default) | Use generated definitions when available. Otherwise, scan the classpath |
| `generated` | Use only generated definitions. Startup fails if none are available |
| `reflection` | Scan the classpath and register Vaxels through reflection. Use this mode to compare behavior with generated code |

## Options

Generated class names include the package name and a hash by default. Set the `vaxcer.module` option to supply a module identifier.

```kotlin
ksp { arg("vaxcer.module", "orders") }
```
