---
description: Configuration files, profiles, precedence, @ConfigurationProperties, and @Value
---

# Configuration

You can configure an app with files, environment variables, system properties, and code, and read the values in the app. Put the settings that vaxcer reads under `vaxcer`. Put your own settings under any path, such as `app` or `payment`.

## Sources and precedence

When several sources set the same key, the first match in this list wins.

1. Code, such as `runVaxcer<App> { port = 9090 }` or `properties("key" to value)`
2. System properties, such as `-Dvaxcer.server.port=9090`
3. Environment variables, such as `VAXCER_SERVER_PORT=9090`
4. Profile files, named `profile-{profile}.{toml,yaml,yml,json,xml}`. When several profiles are active, the last one listed takes precedence.
5. Base files, named `profile.{toml,yaml,yml,json,xml}`

vaxcer reads the base file and each profile file from the classpath, then the working directory (`./`), then `./config/`. For example, if `./profile.toml` and `./config/profile.toml` set the same key, the value under `./config/` wins.

Within the same location, formats take precedence in the order `toml`, `yaml` (`.yaml`, `.yml`), `json`, `xml`. For example, if `profile.toml` and `profile.json` set the same key, the value in `profile.toml` wins.

vaxcer also reads files with the older names `application.toml` and `application-{profile}.toml` and logs a `WARN` message at startup. At the same location, values in a `profile` file win over values in an `application` file. At different locations, the location order applies, so `./config/application.toml` wins over a classpath `profile.toml`.

For a list, vaxcer uses only the value from the highest-priority source and does not merge elements. Maps (`Map<String, String>`) merge by entry. Entries set in the profile file change, and the others keep the values of the base file. Quote keys that contain a dot, as in `"compression.type" = "lz4"`.

## Profiles

To turn on profiles, set `vaxcer.profiles.active = ["prod", "eu"]` in the base file. You can also use a comma-separated string or the environment variable `VAXCER_PROFILES_ACTIVE=prod,eu`. A `vaxcer.profiles.active` value inside a profile file does not turn on other profiles.

Profiles set in code with `profiles("prod")` apply together with the profiles from `vaxcer.profiles.active`. Among profiles, the one applied last takes precedence. vaxcer applies the profiles set in code first, so when both profile files set the same key, it uses the file of the profile from `vaxcer.profiles.active`.

## Key names

`max-content-length`, `maxContentLength`, and `MAX_CONTENT_LENGTH` refer to the same key in a configuration file.

### Unknown property warnings

At startup, vaxcer checks keys in groups declared in [configuration metadata](./ksp#configuration-metadata). For example, if you misspell `vaxcer.health.enabled` as `vaxcer.health.enabld` in `profile.toml`, you see this warning.

```text
Unknown property 'vaxcer.health.enabld' in classpath:profile.toml. Did you mean 'vaxcer.health.enabled'?
```

If the group has a single closest key, the warning suggests it. The warning does not show the value. vaxcer does not correct the typo, so in this example health checks stay on by default.

vaxcer does not check application groups without metadata, map keys, or list indices. In `[vaxcer.env]`, it checks the configuration keys but not the environment variable names. A misspelled list name produces one warning per file.

To find modules that registered no default Vaxels because a configuration key is missing, use the [DevTools `modules` command](./devtools).

### Environment variable names

Replace path separators (`.`) with underscores (`_`), remove hyphens, and convert to uppercase. Each underscore separates path components.

| Environment variable | Configuration key |
|---|---|
| `VAXCER_SERVER_MAXCONTENTLENGTH` | `vaxcer.server.max-content-length` |
| `VAXCER_SERVER_MAX_CONTENT_LENGTH` | `vaxcer.server.max.content.length` |
| `APP_SERVERS_0_HOST` | `app.servers[0].host` |

A path component that contains only digits is a list index.

### Bind a named environment variable {#env-bindings}

To read an environment variable with a fixed name, such as `DB_PASSWORD`, write the configuration key and the variable name under `[vaxcer.env]` in `profile.toml` or a profile file. The following example reads the database password from `DB_PASSWORD`.

```toml
[vaxcer.env]
"vaxcer.data.datasource.password" = { name = "DB_PASSWORD", literal = true, ignore-blank = true }
```

Quote the full configuration key in TOML. In YAML and JSON, use the configuration key as a key under `vaxcer.env`. In XML, place `<entry key="..." name="..."/>` elements under `<vaxcer><env>`.

With `literal = true`, vaxcer does not replace `${...}`. A password such as `x${EXAMPLE}y` keeps its exact text, even when another setting references this key. If you omit `literal`, [placeholders](#placeholders) expand as in other values.

If `DB_PASSWORD` is absent, vaxcer uses the value in the file or the constructor default. Reading a required setting with no value fails. With `ignore-blank = true`, vaxcer also treats an empty or whitespace-only value as an absent variable.

For a key bound this way, the name derived from the key, such as `VAXCER_DATA_DATASOURCE_PASSWORD`, has no effect. Values set in code or system properties win over the environment variable. If several files bind the same key, vaxcer uses only the `name`, `literal`, and `ignore-blank` of the highest-priority file.

### TOML lists and indices

In TOML, use `hosts = ["a", "b"]` for strings and add one `[[servers]]` table per element for objects. Use standard array syntax in YAML and JSON. In code, read the host of the first element with `servers[0].host`.

In XML, repeat the same tag under a root element such as `<profile>`. Add `list="true"` to an object list with a single element. Write a map key that contains a dot as `<entry key="compression.type">lz4</entry>`.

Brackets in configuration paths identify indices or map keys. If a file uses a name with brackets as a key, such as `"items[0]"`, startup fails. The error identifies the file and location.

## Placeholders

Reference another key or environment variable inside a value with `${key}` or `${key:default}`.

```toml
[vaxcer.data.datasource]
password = "${DB_PASSWORD}"

[app]
base-url = "https://${APP_HOST:localhost}:8080"
```

To pass a password or token from code, call `literalProperties("vaxcer.data.datasource.password" to password)` inside `runVaxcer`. A value such as `a${key}b` keeps its literal text, even when another setting references it. To override an earlier call to `properties` or `literalProperties`, spell the key the same way in both calls.

## @ConfigurationProperties

You can group settings with a common prefix into one data class and inject it. vaxcer passes the values under `payment` to the primary constructor and registers the object as a Vaxel.

```kotlin
import org.vaxcer.core.ConfigurationProperties
import java.math.BigDecimal
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@ConfigurationProperties("payment")
data class PaymentProperties(
    val apiUrl: String,                         // payment.api-url, required
    val timeout: Duration = 3.seconds,          // Optional
    val retry: Retry = Retry(),                 // payment.retry.*
    val currencies: List<String> = listOf("KRW"),
    val fees: Map<String, BigDecimal> = emptyMap(),
) {
    data class Retry(val maxAttempts: Int = 3, val backoff: Duration = 200.milliseconds)
}
```

```toml
[payment]
api-url = "https://pay.example.com"
timeout = "5s"
currencies = ["KRW", "USD"]

[payment.retry]
max-attempts = 5
```

- If a required value is missing or cannot be converted, startup fails. The error gives the full key path, such as `payment.retry.max-attempts`.
- Omitting a value uses the constructor default. If there is no default and the parameter is nullable, vaxcer passes `null`.
- Settings follow the same [string conversion rules](./controllers#string-conversion) as request parameters. Nested data classes and `List`, `Set`, and `Map` are supported.

## @Value

You can inject a single configuration value into a constructor parameter. A placeholder can also supply part of a string.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.core.Value

@Component
class Greeter(
    @Value("\${app.greeting:hello}") private val greeting: String,
    @Value("\${app.hosts:a,b}") private val hosts: List<String>,     // Comma-separated values
    @Value("v\${app.version}") private val label: String,
)
```

## Read settings in code

Look up a key in `application.environment` or inject `Environment`.

```kotlin
val port: String? = environment["vaxcer.server.port"]
```

## Server settings in code take precedence

To change the port through an environment variable in production, remove any port setting such as `runVaxcer { port = 0 }` from your code. A value in code overrides both the environment and the configuration file.

For every key and its default, see the [configuration reference](/en/reference/configuration).
