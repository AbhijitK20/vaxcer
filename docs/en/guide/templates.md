---
description: Connect a template engine such as Thymeleaf or FreeMarker and return HTML pages with View
---

# HTML templates

To respond with HTML from a template, register one template engine as a `TemplateEngine` Vaxel and return a `View` with a template name and its data from the handler.

## Render a user list with Thymeleaf {#engine}

Add Thymeleaf to your application's `build.gradle.kts` and register `ThymeleafEngine`.

```kotlin
dependencies {
    implementation("org.thymeleaf:thymeleaf:3.1.7.RELEASE")
}
```

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.web.template.TemplateEngine
import org.thymeleaf.context.Context
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.util.Locale

@Component
class ThymeleafEngine : TemplateEngine {
    private val engine = org.thymeleaf.TemplateEngine().apply {
        setTemplateResolver(ClassLoaderTemplateResolver().apply {
            prefix = "templates/"
            suffix = ".html"
            characterEncoding = "UTF-8"
        })
    }

    override fun render(template: String, model: Map<String, Any?>): String =
        engine.process(template, Context(Locale.ENGLISH, model))
}
```

Return a `View` with the template name and the values that the template reads.

```kotlin
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.template.View

@Controller
class UserPages(private val users: UserService) {
    @GetMapping("/users")
    suspend fun list(): View = View("users", "users" to users.list())
}
```

```html
<!-- src/main/resources/templates/users.html -->
<ul><li th:each="user : ${users}" th:text="${user.name}"></li></ul>
```

`GET /users` returns HTML with one `<li>` for each user. The response has `Content-Type: text/html; charset=UTF-8`. `render` runs on the blocking worker pool, so it can read template files.

## Use FreeMarker {#freemarker}

Add the following dependency to your application and register `FreeMarkerEngine`. For `View("users", …)`, this engine loads `src/main/resources/templates/users.ftlh`. A `.ftlh` template escapes the values it puts into HTML.

```kotlin
dependencies {
    implementation("org.freemarker:freemarker:2.3.35")
}
```

```kotlin
import freemarker.template.Configuration
import org.vaxcer.core.Component
import org.vaxcer.web.template.TemplateEngine
import java.io.StringWriter

@Component
class FreeMarkerEngine : TemplateEngine {
    private val configuration = Configuration(Configuration.VERSION_2_3_34).apply {
        setClassLoaderForTemplateLoading(FreeMarkerEngine::class.java.classLoader, "templates")
        defaultEncoding = "UTF-8"
    }

    override fun render(template: String, model: Map<String, Any?>): String =
        StringWriter().also { configuration.getTemplate("$template.ftlh").process(model, it) }.toString()
}
```

## Status codes and error pages {#status}

Wrap the view in a `ResponseEntity` to set the status or headers. An `@ExceptionHandler` can also return a `View`.

```kotlin
import org.vaxcer.web.annotation.ExceptionHandler
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.ResponseEntity
import org.vaxcer.web.template.View

@ExceptionHandler
fun notFound(error: UserNotFoundException): ResponseEntity<View> =
    ResponseEntity.status(HttpStatus.NOT_FOUND, View("errors/not-found", "id" to error.id))
```

## Things to check {#notes}

- The application does not start if a handler returns a `View` and there is no `TemplateEngine`.
- The engine escapes values for HTML. Do not put user input in syntax that skips escaping, such as `th:utext` in Thymeleaf.
- Do not use a request value as a template name. Depending on the engine, it can read other files or run code.
- A returned `String` is the response body, not a template name. For a library that builds a string, such as kotlinx.html, use [`@Produces(MediaType.TEXT_HTML)`](./formats) without a `TemplateEngine`.
- For a native image, register [metadata](./native-image#metadata-coverage) for the template files and the classes you put in a `View`. The engine can also need its own metadata.
