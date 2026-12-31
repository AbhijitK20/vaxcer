---
description: Thymeleaf, FreeMarker 등 원하는 템플릿 엔진을 연결하고 View로 HTML 응답 보내기
---

# HTML 템플릿

템플릿으로 HTML을 응답하려면 템플릿 엔진 하나를 `TemplateEngine` Vaxel로 등록하고, 핸들러에서 템플릿 이름과 데이터를 담은 `View`를 반환하세요.

## Thymeleaf로 사용자 목록 렌더링하기 {#engine}

앱의 `build.gradle.kts`에 Thymeleaf를 추가하고 `ThymeleafEngine`을 등록하세요.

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

핸들러에서 템플릿 이름과 템플릿이 읽을 값을 `View`에 담아 반환하세요.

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

`GET /users`를 호출하면 사용자마다 `<li>`가 하나씩 있는 HTML을 받습니다. 응답의 `Content-Type`은 `text/html; charset=UTF-8`입니다. `render`는 블로킹 워커 풀에서 실행되므로 템플릿 파일을 읽어도 됩니다.

## FreeMarker 연결하기 {#freemarker}

앱에 다음 의존성을 추가하고 `FreeMarkerEngine`을 등록하세요. 이 엔진은 `View("users", …)`를 `src/main/resources/templates/users.ftlh`에서 찾습니다. `.ftlh` 템플릿은 HTML에 넣을 값을 이스케이프합니다.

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

## 상태 코드와 오류 페이지 {#status}

상태 코드나 헤더를 바꾸려면 `ResponseEntity`로 감싸세요. `@ExceptionHandler`에서도 `View`를 반환할 수 있습니다.

```kotlin
import org.vaxcer.web.annotation.ExceptionHandler
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.ResponseEntity
import org.vaxcer.web.template.View

@ExceptionHandler
fun notFound(error: UserNotFoundException): ResponseEntity<View> =
    ResponseEntity.status(HttpStatus.NOT_FOUND, View("errors/not-found", "id" to error.id))
```

## 주의할 점 {#notes}

- `View`를 반환하는 핸들러가 있는데 `TemplateEngine`이 없으면 앱이 시작되지 않습니다.
- 값의 HTML 이스케이프는 엔진이 담당합니다. Thymeleaf의 `th:utext`처럼 이스케이프하지 않는 문법에 사용자 입력을 넣지 마세요.
- 요청 값을 템플릿 이름으로 쓰지 마세요. 엔진에 따라 다른 파일을 읽거나 코드를 실행할 수 있습니다.
- `String`을 반환하면 템플릿 이름이 아니라 응답 본문이 됩니다. kotlinx.html처럼 문자열을 만드는 라이브러리는 `TemplateEngine` 없이 [`@Produces(MediaType.TEXT_HTML)`](./formats)과 함께 쓰세요.
- 네이티브 이미지에서는 템플릿 파일과 `View`에 담은 클래스의 [메타데이터](./native-image#메타데이터-범위)를 직접 등록하세요. 엔진도 자체 메타데이터가 필요할 수 있습니다.
