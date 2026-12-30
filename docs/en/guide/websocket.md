---
description: Register WebSocket routes, send and receive messages, close connections, set size limits, and enable compression
---

# WebSocket

Register a route with `webSocket` in a `routes` block. This example sends each text message back to the client.

```kotlin
import org.vaxcer.runVaxcer
import org.vaxcer.web.websocket.WebSocketMessage

class App

fun main() {
    runVaxcer<App> {
        routes {
            webSocket("/echo") { session ->
                for (message in session.incoming) {
                    if (message is WebSocketMessage.Text) session.send(message.text)
                }
            }
        }
    }.awaitTermination()
}
```

`webSocket` registers a GET route. A GET request that is not an upgrade gets 426 with an `Upgrade: websocket` header. In a controller, return `HttpResponse.webSocket { session -> ... }`. A request to that controller that is not an upgrade gets 400.

An upgrade request goes through filters and [route access rules](./security) like any other request. The handshake is complete when the handler starts. Check authentication and origin in a filter or an access rule.

Browsers do not apply CORS to cross-origin WebSocket requests. If you authenticate with cookies, check `request.headers["Origin"]` against your allowed origins in a filter before the upgrade.

## Send and receive messages

| API | Behavior |
|---|---|
| `session.incoming` | Channel of received messages, each a `WebSocketMessage.Text` or `WebSocketMessage.Binary`. The channel closes after the last message when the client closes the connection. |
| `session.send(text)`, `session.send(bytes)` | Sends a text or binary message. Raises `IOException` if the connection is closed. |
| `session.close(code, reason)` | Sends a close frame and closes the connection. |
| `session.request` | The upgrade request, with its path variables, headers, and cookies. |

The server joins fragmented frames into one message. It answers pings with pongs. If the handler stops reading messages, the server stops reading from the socket, so messages do not accumulate in memory.

## Closing

| Situation | Close code |
|---|---|
| The handler returns normally | `1000` |
| The server starts a [graceful shutdown](./server#graceful-shutdown), or the handler is cancelled | `1001` |
| The [blocking worker queue](./execution-model#limit-the-worker-queue) rejects the handler's work because the queue is full or the wait expires | `1013` |
| The handler fails with another exception | `1011` |
| A message exceeds a size limit | `1009` |
| A frame is malformed | `1002` |

When the client closes first, the server replies at once and closes the connection. The handler can still read the messages that arrived before the close frame. If it is still running after five seconds, the server cancels it. During this time, `session.send` raises `IOException`. If the handler replies to each message, check `session.isOpen` before sending so that it can process the rest.

If the server closes first or the connection drops without a close frame, the server cancels the handler as soon as the connection ends and discards unread messages.

If a connection receives nothing for `vaxcer.server.idle-timeout`, the server sends a ping. If nothing arrives during the next period either, the server closes the connection. With `idle-timeout = "0s"`, the server sends no pings.

## Size limits

```toml
[vaxcer.server.websocket]
max-frame-size = "64KB"
max-message-size = "1MB"
```

`max-frame-size` limits one frame, and `max-message-size` limits one message after its fragments are joined. A message over a limit closes the connection with `1009`.

## Compression

```toml
[vaxcer.server.websocket]
compression = true
```

With compression on, the server accepts the permessage-deflate extension (RFC 7692) when the client offers it in `Sec-WebSocket-Extensions`. Handler code does not change.

- `max-message-size` applies to the decompressed message. A message over the limit closes the connection.
- Compression costs CPU and memory on each connection. Leave it off if you mainly send binary data that is already compressed.

## Limitations

- WebSocket works only on HTTP/1.1 connections. It is not available on HTTP/2 (RFC 8441) or HTTP/3 connections. On a server with HTTP/2 or HTTP/3 enabled, clients that connect with HTTP/1.1 can still use WebSocket.
- Open sessions do not count toward [`max-concurrent-requests`](./server#concurrency). To limit the number of sessions, count them in your app.
