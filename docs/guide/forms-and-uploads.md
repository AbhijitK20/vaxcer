---
description: 폼 필드 바인딩, 업로드한 파일 저장, 요청 크기 한도, 람다 라우트에서 폼 읽기
---

# 폼과 파일 업로드

`application/x-www-form-urlencoded`와 `multipart/form-data` 본문의 필드와 파일을 컨트롤러에서는 `@FormField`로, 람다 라우트에서는 `request.form()`으로 받으세요.

## 폼 필드와 파일 받기 {#form-fields}

파일 하나는 `FilePart`로, 같은 이름의 파일 여러 개는 `List<FilePart>`로 받으세요. 다음 핸들러는 `userId`로 저장 경로를 정하고 업로드한 파일의 크기를 반환합니다.

```kotlin
import org.vaxcer.web.annotation.FormField
import org.vaxcer.web.annotation.PostMapping
import org.vaxcer.web.http.FilePart

@PostMapping("/avatars")
suspend fun upload(
    @FormField userId: Long,
    @FormField file: FilePart,
    @FormField caption: String? = null,
): String {
    file.transferTo(avatars.pathFor(userId))
    return "saved ${file.size} bytes"
}
```

- 폼 필드의 텍스트는 [문자열 변환 규칙](./controllers#문자열-변환)에 따라 파라미터에 선언한 타입으로 변환합니다.
- 단일 값을 생략하면 Kotlin 기본값을 사용합니다. 기본값이 없으면 nullable 파라미터는 `null`을 받고, 필수 파라미터가 빠지면 400으로 응답합니다.
- 다른 `Content-Type`이면 415, 본문의 형식이 잘못됐으면 400, 필드와 파일을 합쳐 1,000개를 넘으면 413으로 응답합니다.

## 파일 읽기와 저장 {#file-parts}

`FilePart.filename`은 클라이언트가 보낸 파일 이름입니다. 예를 들어 `filename="report;v2.pdf"`는 `report;v2.pdf`로 읽습니다. 파일 경로로 쓰기 전에 검증하세요.

| 멤버 | 동작 |
|---|---|
| `size` | 바이트 단위 크기 |
| `suspend fun bytes()` | 내용 전체를 `ByteArray`로 읽습니다. 큰 파일에는 다른 멤버를 쓰세요. |
| `inputStream()` | 내용을 읽는 스트림을 엽니다. 이벤트 루프 밖에서 읽고 스트림을 닫으세요. |
| `suspend fun transferTo(path)` | 지정한 경로에 저장합니다. 그 경로에 파일이 있으면 덮어씁니다. |

핸들러가 반환하면 서버가 임시 파일을 삭제합니다. 나중에 읽거나 응답 스트림에서 사용할 파일은 핸들러 안에서 `transferTo`로 저장하세요.

## 파일과 요청 크기 제한 {#file-limits}

`@FormField`나 `Form` 파라미터가 있는 메서드는 요청 본문을 스트림으로 읽습니다. `vaxcer.server.multipart`에서 파일 하나의 크기는 `max-file-size`로, 폼 본문 전체의 크기는 `max-request-size`로 제한하세요. `vaxcer.server.max-streaming-content-length`를 설정했다면 전체 본문에는 그 한도도 적용됩니다.

```toml
[vaxcer.server.multipart]
max-file-size = "100MB"       # Largest file. Default 10MB
max-request-size = "200MB"    # Largest form body. Default 10MB
file-size-threshold = "256KB" # Larger files go to a temporary file. Default 256KB
location = "/var/tmp/uploads" # Defaults to java.io.tmpdir
```

- 두 한도 중 하나라도 넘으면 413으로 응답합니다. 요청의 `Content-Length`가 전체 한도를 넘으면 본문을 읽지 않고 응답합니다.
- `multipart/form-data`의 텍스트 필드와 작은 파일은 요청당 10MiB의 메모리를 함께 씁니다. 파일을 읽다가 이 한도나 `file-size-threshold`를 넘으면 그 파일을 임시 파일에 씁니다. 텍스트 필드를 읽다가 메모리 한도를 넘으면 413으로 응답합니다.

## 람다 라우트에서 폼 읽기 {#lambda-routes}

`request.form()`을 호출해 폼 필드와 파일을 읽으세요. 람다 라우트는 기본으로 본문 전체를 메모리에 담으므로 업로드한 파일도 메모리에 남고, `vaxcer.server.max-content-length`(기본값 10MB)도 적용됩니다. 큰 파일을 받거나 임시 파일을 쓰려면 `streamingBody = true`로 등록하세요.

다음 라우트는 `file` 필드로 받은 파일의 크기를 바이트 단위로 반환합니다.

```kotlin
post("/upload/size", streamingBody = true) { request ->
    val file = request.form().file("file")
        ?: return@post HttpResponse.text("Missing file", HttpStatus.BAD_REQUEST)
    HttpResponse.ok(file.size.toString())
}
```

업로드 요청을 테스트하려면 [`TestClient`의 `multipart`](./testing#폼-파일-쿠키)를 사용하세요.
