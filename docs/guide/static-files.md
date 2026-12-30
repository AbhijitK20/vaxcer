---
description: 클래스패스나 디렉터리의 정적 파일 제공, 캐시 헤더, 범위 요청, 사전 압축 파일, 경로 규칙
---

# 정적 파일

`src/main/resources/static`에 파일을 두면 별도 설정 없이 제공됩니다. `static/index.html`은 `/`에서, `static/css/site.css`는 `/css/site.css`에서 응답합니다.

다른 디렉터리를 추가하거나 캐시 헤더를 지정하려면 `profile.toml`을 수정하세요. 다음 예제는 `/var/www/public`의 파일도 제공합니다.

```toml
[vaxcer.static]
enabled = true
locations = ["classpath:static", "file:/var/www/public"]
path = "/"
cache-control = "max-age=3600"
precompressed = true
```

| 키 | 기본값 | 동작 |
|---|---|---|
| `enabled` | `true` | 정적 파일 제공 여부 |
| `locations` | `["classpath:static"]` | 파일을 찾을 위치. `classpath:`는 클래스패스 디렉터리, `file:`은 파일 시스템 디렉터리입니다. 앞에 쓴 위치부터 찾습니다. |
| `path` | `/` | 정적 파일을 제공할 URL 경로. `/assets`로 지정하면 `/assets/app.js`가 `app.js`를 찾습니다. |
| `cache-control` | 없음 | 정적 응답에 붙일 `Cache-Control` 값 |
| `precompressed` | `false` | 클라이언트가 받아들이면 같은 위치의 `.br`, `.gz` 파일을 대신 제공 |

## 동작 규칙

- 등록된 라우트가 우선합니다. 어떤 라우트와도 맞지 않는 GET, HEAD 요청만 정적 파일을 찾습니다. 파일도 없으면 404로 응답합니다.
- `/`나 `/docs/`처럼 디렉터리 경로를 요청하면 그 디렉터리의 `index.html`을 제공합니다. 끝에 슬래시가 없는 `/docs`는 디렉터리로 처리하지 않습니다.
- `Content-Type`은 파일 확장자로 정합니다. 모르는 확장자는 `application/octet-stream`입니다.
- 파일의 수정 시각을 알 수 있으면 `Last-Modified`를 보냅니다. 파일 크기까지 알 수 있으면 `ETag`도 보냅니다.
- 요청의 `If-None-Match`에 파일의 `ETag`와 일치하는 태그가 있으면 304를 반환합니다. `If-None-Match`가 없으면 `If-Modified-Since`를 확인하고, 그 시각 이후 파일이 바뀌지 않았으면 304를 반환합니다.
- 크기가 1MiB(1,048,576바이트)를 넘거나 크기를 알 수 없는 파일은 나눠 보냅니다.

## 범위 요청

크기를 아는 파일에는 `Accept-Ranges: bytes`를 붙이고, GET 요청의 `Range` 헤더를 처리합니다. 동영상 탐색이나 중단된 다운로드 재개에 쓰입니다.

| 요청 | 응답 |
|---|---|
| `Range: bytes=0-1023` | 206과 처음 1,024바이트. `Content-Range: bytes 0-1023/<크기>` |
| `Range: bytes=1024-` | 206과 1,024번째 바이트부터 끝까지 |
| `Range: bytes=-512` | 206과 마지막 512바이트 |
| 시작 위치가 파일 크기 이상 | 416과 `Content-Range: bytes */<크기>` |
| 범위가 여러 개이거나 형식이 잘못됨 | 200과 파일 전체 |

`If-Range`가 있으면 그 값이 현재 `ETag`나 `Last-Modified`와 같을 때만 범위를 적용합니다. 이 검사에는 강한 `ETag`를 쓰세요. 약한 태그를 보내거나 값이 일치하지 않으면 200과 파일 전체를 받습니다.

## 사전 압축 파일

`precompressed = true`이면 빌드 단계에서 만든 압축 파일을 제공합니다. `app.js` 요청에 `Accept-Encoding: br`이 있고 같은 위치에 `app.js.br`이 있으면 그 파일을 보냅니다. `gzip`이면 `app.js.gz`를 찾습니다.

- 응답에는 `Content-Encoding`과 원본 파일의 `Content-Type`이 붙습니다.
- 캐시가 인코딩별로 응답을 구분하도록 모든 정적 응답에 `Vary: Accept-Encoding`을 붙입니다.
- 클라이언트가 둘 다 받아들이면 `q` 값이 높은 쪽을 고릅니다. 같으면 요청에 먼저 쓴 쪽을 고릅니다.
- 원본 파일이 없으면 압축 파일만 있어도 404로 응답합니다.
- 압축 파일 응답은 범위 요청을 지원하지 않습니다.

네이티브 이미지에는 클래스패스의 `static/` 아래 파일이 자동으로 들어갑니다. 다른 클래스패스 위치를 쓰려면 [네이티브 이미지](./native-image#제약)를 참고하세요.

## 보안

- 경로에 `.`, `..` 세그먼트, 백슬래시, NUL 문자가 있으면 404로 응답합니다. `file:` 위치에서는 심볼릭 링크를 따라 위치 밖으로 나가는 파일도 제공하지 않습니다.
- 정적 파일 응답은 [라우트 접근 정책](./security)을 거치지 않습니다. 보안 모듈을 켜도 정적 위치의 파일은 누구나 읽을 수 있습니다. 인증이 필요한 파일은 컨트롤러로 제공하세요.
- `file:` 위치에는 공개할 파일만 두세요. 업로드 디렉터리를 지정하면 사용자가 올린 HTML도 같은 출처에서 열립니다.
