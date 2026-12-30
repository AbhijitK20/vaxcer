---
description: Run the commands of a vaxcer app in a local shell or from a script
---

# Shell commands

To run your app's services as terminal commands, add `vaxcer-shell`. Commands use the configuration, profiles, and constructor injection of the app. Standalone commands do not open an HTTP port or start background workers.

The examples below assume a project that applies the `application` plugin and the [serialization plugin](./json).

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-shell:1.5.0")
}
```

## Declare commands

Create a `@ShellComponent` class in the package of the app class or a subpackage, and annotate each public command function with `@Command`. If you register commands that start with the same words, such as `user` and `user list`, the shell runs the longest match for the input.

```kotlin
package com.example

import org.vaxcer.core.Service
import org.vaxcer.shell.Argument
import org.vaxcer.shell.Command
import org.vaxcer.shell.Option
import org.vaxcer.shell.ShellComponent
import org.vaxcer.shell.runShell
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.serialization.Serializable

class App

@Serializable
data class User(val id: Long, val name: String)

@Service
class Users {
    private val users = listOf(User(1, "Kim"), User(2, "Lee"))

    suspend fun find(id: Long): User = users.first { it.id == id }
    fun list(limit: Int): Flow<User> = users.take(limit).asFlow()
}

@ShellComponent
class UserCommands(private val users: Users) {
    @Command("user find", description = "Find a user by ID")
    suspend fun find(@Argument id: Long): User = users.find(id)

    @Command("user list")
    fun list(@Option limit: Int = 20): Flow<User> = users.list(limit)
}

fun main(args: Array<String>) {
    exitProcess(runShell<App>(args))
}
```

## Run a single command

If you saved the example in `App.kt`, set the main class to `com.example.AppKt`. Create the launcher with `installDist`, then run a command. Replace `demo` with your Gradle project name. On Windows, use `gradlew.bat` and `build\install\demo\bin\demo.bat`.

```console
$ ./gradlew installDist
$ build/install/demo/bin/demo user find 1 --format json
{"id":1,"name":"Kim"}
$ build/install/demo/bin/demo user list --limit 2
{"id":1,"name":"Kim"}
{"id":2,"name":"Lee"}
```

Running a command creates every Vaxel, so enabled database migrations also run. `--help` and `user list --help` print help without creating services.

### Take arguments and options

- `@Argument` takes values in positional order. To pass a value that starts with `--`, put the separator `--` before it.
- `@Option` accepts both `--limit 2` and `--limit=2`. To set the name yourself, use `@Option("page-size")`. If no value follows a Boolean option, the value is `true`.
- Strings are converted with the [same rules as request parameters](./controllers). If you omit an argument, its Kotlin default applies. If it has no default and is nullable, it receives `null`.

### Read results in a script

Only the return value of the command goes to standard output. While the command runs, anything written to `System.out`, such as `println` output, goes to standard error. If you configure your own logging provider, send its logs to standard error too.

| Exit code | Meaning |
|---|---|
| 0 | Success |
| 1 | App startup or command execution failed |
| 2 | Invalid input |

## Choose an output format

Pass `--format text`, `--format table`, `--format json`, or `--format ndjson`. The default is text for single values, a tab-separated table for `Iterable`, and NDJSON for `Flow`. A function that returns `Unit` prints nothing.

The shell prints each `Flow` element as it arrives. `json` writes all elements in one array, so the array is incomplete if an error occurs partway. To process results line by line, use `ndjson`.

## Start a local session

Run the launcher with `shell` or with no arguments. To end the session, enter `exit`.

```console
$ build/install/demo/bin/demo shell
vaxcer> help user
Commands:
  user find <id>    Find a user by ID
  user list [--limit <value>]
  help [command]    Show help
  exit              Leave the interactive shell
Output: --format text|table|json|ndjson
vaxcer> user find 1
User(id=1, name=Kim)
vaxcer> exit
```

Press Tab for completion and use the arrow keys to recall commands from this session. Ctrl+C cancels the running command. Blocking code that does not respond to coroutine cancellation keeps running until it finishes. These keys might not work in a limited console, such as one with `TERM=dumb`.

JDK 25 can print a native access warning for JLine, the terminal library. To allow native access, add `--enable-native-access=ALL-UNNAMED` to the JVM options. This option applies to every library on the classpath.

## Share a running app's services {#share-a-running-application-s-services}

For an app started with `runVaxcer`, add the following setting to a local profile, such as `profile-dev.toml`.

```toml
[vaxcer.shell]
enabled = true
```

If you run the app directly in a terminal, the shell starts with it and shares its Vaxels. The shell does not start if no terminal is connected to the JVM. `./gradlew run` does not connect a terminal to the app, so use the launcher that `installDist` creates. The server keeps running after you leave the shell.

If you do not set `vaxcer.shell.enabled`, it follows the value of `vaxcer.devtools.enabled`. Both settings default to `false`.

**Anyone with access to the console can run every command.** Give access only to authorized users.

When you stop the app, vaxcer cancels the running command. If the shell session does not end within five seconds, vaxcer logs a warning and continues the shutdown.
