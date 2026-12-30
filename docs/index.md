---
layout: home
title: 기술 문서
description: vaxcer로 Kotlin 코루틴 기반 HTTP 서버를 만들고 실행하는 방법
---

<div class="manual-intro">
<div>

# Kotlin 코루틴으로<br> HTTP 요청 처리하기 {#vaxcer}

vaxcer는 Kotlin과 Netty로 HTTP 서버를 만드는 웹 프레임워크입니다. 컨트롤러 함수에 어노테이션을 붙여 요청 경로를 지정하고, 필요한 서비스는 생성자로 받습니다. 핸들러가 일시 중단된 동안 이벤트 루프는 다른 요청을 처리합니다.

<a class="start-guide" href="./guide/getting-started">첫 앱 실행하기 →</a>

</div>
<div class="route-example">

<header>HelloController.kt</header>

```kotlin
@Controller
class HelloController {
    @GetMapping("/hello/{name}")
    suspend fun hello(
        @PathVariable name: String
    ) = mapOf(
        "message" to "Hello, $name!"
    )
}
```

<samp>GET /hello/Ada → {"message":"Hello, Ada!"}</samp>

</div>
</div>

<div class="manual-topics">
<div>

## 요청 처리

[컨트롤러](/guide/controllers)에서 HTTP 메서드와 경로를 지정하고 요청 값을 함수 파라미터로 받습니다. 서버는 시작할 때 경로 충돌과 누락된 의존성을 검사합니다.

[의존성 주입](/guide/di) · [이벤트 루프와 블로킹 코드](/guide/execution-model) · [인증과 인가](/guide/security)

</div>
<div>

## 데이터와 메시징

앱에 필요한 [데이터 모듈](/guide/data/)을 선택하세요.

[관계형 데이터베이스 (RDB)](/guide/data/rdb/) · [Redis](/guide/redis) · [Kafka](/guide/data/kafka/)

</div>
<div>

## 빌드와 운영

[KSP](/guide/ksp)를 적용하면 컴파일할 때 핸들러 호출 코드를 생성합니다. 네이티브 실행 파일을 배포하려면 [GraalVM 네이티브 이미지](/guide/native-image)를 참고하세요.

[Java와 Kotlin 지원 범위](/guide/getting-started#지원-범위) · [설정 레퍼런스](/reference/configuration) · [Prometheus 메트릭](/guide/metrics)

</div>
</div>

저장소의 가이드는 `main`을 기준으로 작성합니다. 앱을 실행하려면 Java 25 이상이 필요합니다. 업그레이드하기 전에 [버전별 변경 사항](/reference/changelog)을 확인하세요.

AI 도구용 [문서 목록](/llms.txt)과 [전체 본문](/llms-full.txt)에는 한국어와 영어 페이지가 모두 들어 있습니다.

## 후원자 {#sponsors}

<!-- #region sponsor-list -->
<div class="sponsor-list">
  <a href="https://github.com/team-cowork"><img src="https://github.com/team-cowork.png?size=64" alt="team-cowork" width="32" height="32"></a>
  <a href="https://github.com/ZaMan0806"><img src="https://github.com/ZaMan0806.png?size=64" alt="ZaMan0806" width="32" height="32"></a>
  <a href="https://github.com/LIMSIHYEON"><img src="https://github.com/LIMSIHYEON.png?size=64" alt="LIMSIHYEON" width="32" height="32"></a>
</div>
<!-- #endregion sponsor-list -->
