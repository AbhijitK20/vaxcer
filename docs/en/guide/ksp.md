---
description: Generate Vaxel definitions, handler calls, and native image metadata with KSP
---

# KSP code generation

Apply `vaxcer-ksp` to generate the following code at compile time. It also finds route and dependency errors during compilation. KSP stands for Kotlin Symbol Processing.

| Generated output | Purpose |
|---|---|
| Vaxel definitions | Register Vaxels without scanning the classpath. If the constructor can be called directly, vaxcer creates the Vaxel without reflection |
| Handler calls | Call handler functions directly, without reflection |
| Native image metadata | Supply the reflection metadata that a [native image](./native-image) build needs |
| SQL repository implementations | Bind the arguments of `@Select` methods and return a single result, a list, or a `Flow`. [SQL repositories](./data/sql-repositories) |

Add the KSP plugin and the processor to `build.gradle.kts`. You can keep your app code.

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.16"
}

kotlin { jvmToolchain(25) }

dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
    ksp("org.vaxcer:vaxcer-ksp:1.5.0")
}
```

When you start the app, the log shows how much of the generated code it uses. In this example, all eight handlers use generated calls.

```text
Using 12 generated Vaxel definitions; skipping classpath scanning
Registered 8 handlers, 8 with generated invokers
```

## Compile-time validation {#validation}

If KSP finds one of these errors, it reports the source location and cause and fails the build.

- A controller binds a `@PathVariable` that does not occur in the combined class and method path. For example, use `@PathVariable("id") userId: Long` for a parameter named `userId` on `/users/{id}`. A controller may omit unused variables.
- Two unconditional controller handlers in the same module and package use the same HTTP method, path, and `@ApiVersion` value. Renaming a path variable does not change the route. The error points to both declarations.
- `@RequestMapping` on a controller or HTTP client function has no HTTP method, or its `method` value does not match any `HttpMethod` entry. Matching is case-insensitive. For example, `"get"` is valid and `"GEET"` is invalid.
- An [HTTP client](./http-client) method has no mapping or more than one mapping. Each method must specify exactly one HTTP method, bind all path variables, and declare at most one `@RequestBody`.
- A `@Vaxel` factory method is a `suspend` function or returns a nullable type.
- A [SQL repository](./data/sql-repositories) query has a named parameter without a matching argument, or an unused argument. Names that depend on the database dialect are checked when the repository is created.

vaxcer checks these routes for conflicts when the app starts.

- Routes in different packages or modules
- Routes of controllers that depend on profiles or configuration values
- Routes added in code

## Check component modules in the app build {#module-checks}

Apply KSP to every module that contains components. If the app finds any generated Vaxel definitions in the packages to scan, it does not scan the classpath. If you leave KSP out of one module, the controllers and services in that module are not registered.

To find missing modules at build time, give each component module a unique ID. This is the configuration for the `orders` module. Set `payments` in the `payments` module.

```kotlin
// orders/build.gradle.kts
ksp { arg("vaxcer.module", "orders") }
```

Apply the same plugin and processor to the app module. Add the component modules to its dependencies and list their IDs in `vaxcer.requiredModules`. Leave out modules that contain only DTOs.

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":orders"))
    implementation(project(":payments"))
}

ksp {
    arg("vaxcer.requiredModules", "orders,payments")
}
```

If KSP cannot find the generated code of a listed module, it reports the module ID and fails the build. Check the dependency, processor, and module ID, then rebuild that module.

### Check required constructor arguments

To find missing required Vaxels and circular dependencies at compile time, list the packages to check in `vaxcer.closedPackages` in the app module. KSP also checks their subpackages.

```kotlin
ksp { arg("vaxcer.closedPackages", "shop.orders,shop.payments") }
```

List only packages that the app scans in full and whose Vaxels all come from the app and the modules in `vaxcer.requiredModules`. If code or another module registers a Vaxel for a type, leave out the package of that type. Otherwise, KSP can report a Vaxel as missing when it exists.

The error shows the constructor parameter and the dependency path. KSP checks constructor parameters that have no default value and are not nullable. It does not check the following, so verify them by starting the app.

- Generic types, `@Value` parameters, and `vararg` parameters
- Dependencies whose result depends on registration conditions or candidate selection
- Parameters of `@Vaxel` factory methods

## Code that uses reflection {#rules}

If KSP cannot generate a direct constructor or handler call, vaxcer uses reflection for that Vaxel or handler only. Registration conditions, `@Value`, configuration binding, and dependency selection follow the same rules in both cases.

| Target | When vaxcer uses reflection |
|---|---|
| Vaxel | The class or constructor is `private` or `protected`, or a constructor parameter has a default value or is a `vararg` |
| Vaxel | The constructor or `@Vaxel` factory takes a [Vaxel with a type argument](#generic-types), such as `Store<Order>` |
| Handler | The function or controller class is `private` or `protected`, or uses a type variable |
| Handler | The function has a `vararg` parameter, or four or more parameters with default values |
| Handler | The function has a parameter with a default value, and the controller has another function with the same name. Inherited functions and functions that are not routes also count |

You cannot register a class that has several constructors and no primary constructor as a Vaxel. The app fails to start even with KSP, so declare a primary constructor.

To see why vaxcer uses reflection, check the `info` log of the KSP task.

```bash
./gradlew kspKotlin --rerun --info
```

### Inject generic types {#generic-types}

These rules also apply to apps that do not use KSP.

When you inject `Store<Order>`, the container looks for Vaxels of type `Store` and ignores the type argument. If you register implementations with different type arguments, use `@Qualifier` to select one by its Vaxel name.

`List<Store<Order>>` receives only the Vaxels whose class implements `Store<Order>`. A Vaxel that `@Qualifier` selects is also left out if its type argument differs. If a `@Vaxel` factory returns `Store<Order>`, the container checks the class of the created object instead of the return type. If that class has a type parameter, such as `MemoryStore<T>`, the container cannot check the type argument and the app fails to start. In that case, declare a class with a fixed type argument or select the Vaxel with `@Qualifier`.

## Read configuration keys in a tool {#configuration-metadata}

`vaxcer-ksp` generates `META-INF/vaxcer/configuration-metadata.json` in each module that declares `@ConfigurationProperties`. vaxcer modules provide their built-in keys at the same path. In a tool such as an editor, call `classLoader.getResources("META-INF/vaxcer/configuration-metadata.json")` to open the files of all modules and combine their `properties` lists.

```kotlin
@ConfigurationProperties("payment")
data class PaymentProperties(
    val apiUrl: String,
    val retry: Retry = Retry(),
) {
    data class Retry(val maxAttempts: Int = 3)
}
```

This class produces the following entries. The `payment.retry` entry is omitted.

```json
{
  "version": 1,
  "properties": [
    {"name": "payment.api-url", "type": "kotlin.String", "required": true, "nullable": false, "hasDefault": false},
    {"name": "payment.retry.max-attempts", "type": "kotlin.Int", "required": false, "nullable": false, "hasDefault": true}
  ]
}
```

- If `required` is `true`, binding the object needs this key. It is `false` if the parameter has a default or is nullable. It is also `false` for collections, maps, and nested objects whose constructor parameters can all be omitted.
- `nullable` shows whether the parameter accepts `null`, and `hasDefault` shows whether it has a default. The file does not contain default values or values from configuration files or environment variables.
- In `name`, `[]` is a list element and `.*` is any map key. For example, `servers[].host` describes paths such as `servers[0].host`.
- `type` includes type arguments. For an enum, `enumValues` lists the constant names.
- `description` contains the KDoc of the property, or the `@property` or `@param` text in the KDoc of the class. If there is no text, the field is omitted.
- Process only files with a `version` that your tool supports, and ignore unknown fields. If the meaning or structure of an existing field changes, `version` increases.

## vaxcer.di.mode

Set `vaxcer.di.mode` in `profile.toml` to choose whether to use the generated code.

| Value | Behavior |
|---|---|
| `auto` (default) | Use generated definitions if they exist. Otherwise, scan the classpath |
| `generated` | Use only generated definitions. The app fails to start if there are none |
| `reflection` | Scan the classpath, and use reflection to register Vaxels and call handlers. Use this mode to check whether generated code causes a problem |

## Options

Set these options with `ksp { arg("name", "value") }` in `build.gradle.kts`.

| Option | Default | Description |
|---|---|---|
| `vaxcer.module` | A name built from the package name and a hash | Module ID to use in the names of generated classes. Required for [module checks](#module-checks) |
| `vaxcer.requiredModules` | None | Comma-separated IDs of the modules that must have generated code |
| `vaxcer.closedPackages` | None | Comma-separated packages in which to check constructor parameters |
