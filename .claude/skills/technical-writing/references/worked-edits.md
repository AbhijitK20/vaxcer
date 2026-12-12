# Worked edits

These examples show how to edit a passage when a shorter sentence could change what a reader does. For a different release, check its implementation or documentation before reusing the details.

## Give a quickstart a stopping point

A reader installs the framework to see one request succeed. If a compatibility matrix, advanced tuning settings, and several routing styles all precede that request, even accurate prose makes the reader choose between details they cannot yet evaluate.

Keep the required JDK and dependency beside the install step. Follow them with the smallest handler, the start command, and a request with its expected response. Readers can stop there. Link to the full compatibility matrix for people who build from source. The version needed to run the example still belongs above the command.

## Keep the actor and the retry trigger

A Redis guide says that setting `fail-fast = false` defers the connection until the first command. Concurrent callers share that connection attempt. If it fails, the caller gets the error and a later call can try again.

**Draft**

> Deferred initialization provides a seamless recovery experience in the event of connectivity issues.

**Edit**

> With `fail-fast = false`, the first Redis command opens the connection. Concurrent callers wait for the same attempt. If it fails, the caller receives an error. The next call tries to connect again.

A reader deciding whether to handle the error needs the last two sentences. “Redis keeps retrying” would imply a background retry loop. If all you have is the draft, verify the retry behavior before supplying that detail.

## Check the configuration key against the source

Suppose a quickstart installs vaxcer `1.2.1` but shows `[vaxcer.server]` from the development branch. A TOML syntax check passes. The installed release reads the port from `[server]`.

Check the key against the current implementation and run the quickstart with the local checkout. Use `[vaxcer.server]` in the quickstart. Explain the change from `[server]` in the release notes, where readers upgrading an application need both names.

## Keep the condition when shortening a reference

The vaxcer HTTP client passes its read timeout to the JDK's built-in client and reads the response as a byte array. “Limits response time” leaves a reader debugging a slow download guessing whether the transfer counts toward the limit.

State when the clock starts, then show what each version measures. The clock starts when the client begins executing the request.

| Runtime | The timeout applies until |
|---|---|
| JDK 25 | The client receives the response headers. |
| JDK 26 | The client finishes reading the response body, if present. |

Oracle's release notes describe both the earlier behavior and the change in JDK 26. [Oracle JDK 26 release notes, JDK-8208693](https://www.oracle.com/java/technologies/javase/26-relnote-issues.html)
