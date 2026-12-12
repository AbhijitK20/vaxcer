---
description: 폼 필드 바인딩, 업로드한 파일 저장, 요청 크기 한도, 람다 라우트에서 폼 읽기
---

# 폼과 파일 업로드

컨트롤러에서 `@FormField`로 `application/x-www-form-urlencoded`와 `multipart/form-data` 본문의 필드를 받습니다. 람다 라우트에서는 `request.form()`을 사용하세요.

## 폼 필드와 파일 받기 {#form-fields}

파일 하나는 `FilePart`로, 같은 이름의 파일 여러 개는 `List<FilePart>`로 받으세요. 다음 핸들러는 `userId`로 저장 경로를 정하고 업로드한 파일의 크기를 반환합니다.

```kotlin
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

- 폼 필드의 텍스트는 파라미터에 선언한 타입으로 변환합니다. [문자열 변환 규칙](./controllers#문자열-변환)
- 단일 값을 생략하면 Kotlin 기본값을 사용합니다. 기본값이 없으면 nullable 파라미터는 `null`을 받고, 필수 파라미터가 빠지면 400으로 응답합니다.
- 다른 `Content-Type`이면 415로 응답합니다. 형식이 잘못된 본문은 400, 필드가 1,000개를 넘으면 413으로 응답합니다.

## 파일 읽기와 저장 {#file-parts}

`FilePart.filename`은 클라이언트가 보낸 파일 이름입니다. 예를 들어 `filename="report;v2.pdf"`는 `report;v2.pdf`로 읽습니다. 파일 경로로 쓰기 전에 검증하세요.

| 멤버 | 동작 |
|---|---|
| `size` | 바이트 단위 크기 |
| `suspend fun bytes()` | 내용 전체를 `ByteArray`로 읽음. 큰 파일에는 다른 멤버를 쓰세요 |
| `inputStream()` | 스트림을 열어 내용을 읽음. 임시 파일은 이벤트 루프 밖에서 읽고 스트림을 닫으세요 |
| `suspend fun transferTo(path)` | 지정한 경로에 저장. 가능하면 임시 파일을 목적지로 이동함 |

핸들러가 반환하면 서버가 임시 파일을 삭제합니다. 나중에 읽거나 응답 스트림에서 사용할 파일은 핸들러 안에서 `transferTo`로 저장하세요.

## 파일과 요청 크기 제한 {#file-limits}

`@FormField`나 `Form` 파라미터가 있는 메서드는 요청 본문을 스트림으로 읽습니다. `vaxcer.server.multipart.max-file-size`는 파일 하나의 크기를, `max-request-size`는 폼 본문 전체의 크기를 제한합니다. `vaxcer.server.max-streaming-content-length`를 설정했다면 전체 본문에는 그 한도도 적용됩니다.

```toml
[vaxcer.server.multipart]
max-file-size = "100MB"       # Largest file. Default 10MB
max-request-size = "200MB"    # Largest form body. Default 10MB
file-size-threshold = "256KB" # Larger files go to a temporary file
location = "/var/tmp/uploads" # Defaults to java.io.tmpdir
```

- 파일 하나가 `max-file-size`를 넘거나 전체 본문이 `max-request-size`를 넘으면 413으로 응답합니다. 요청의 `Content-Length`가 전체 한도를 넘으면 폼을 읽기 전에 응답합니다. 그 밖에는 본문을 읽으면서 두 한도를 검사합니다.
- 스트리밍 라우트에서 `multipart/form-data`를 읽을 때는 텍스트 필드와 작은 파일이 요청당 10 MiB의 메모리를 공유합니다. 파일을 더 읽다가 이 한도나 `file-size-threshold`를 넘으면 해당 파일을 임시 파일에 씁니다. 텍스트 필드를 더 읽다가 메모리 한도를 넘으면 413으로 응답합니다.

## 람다 라우트에서 폼 읽기 {#lambda-routes}

`request.form()`을 호출해 폼 필드와 파일을 읽으세요. 한 요청 안에서는 처음 파싱한 결과를 재사용합니다. 람다 라우트는 기본적으로 본문을 버퍼링하므로 `vaxcer.server.max-content-length`도 적용됩니다. 큰 파일을 받으려면 스트리밍을 켜세요. 다음 라우트는 `file` 필드로 받은 파일의 크기를 바이트 단위로 반환합니다.

```kotlin
post("/upload/size", streamingBody = true) { request ->
    val file = request.form().file("file")
        ?: return@post HttpResponse.text("Missing file", HttpStatus.BAD_REQUEST)
    HttpResponse.ok(file.size.toString())
}
```

버퍼링하는 라우트에서는 업로드한 파일도 메모리에 둡니다. `file-size-threshold`로 임시 파일을 쓰려면 위 예제처럼 스트리밍을 켜세요.

업로드 요청을 테스트하려면 `TestClient`의 `multipart`를 사용하세요. [파일을 보내는 테스트 예제](./testing#폼-파일-쿠키)
