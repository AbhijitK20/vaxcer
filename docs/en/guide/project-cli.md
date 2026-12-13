---
description: Generate a Gradle project with the vaxcer command and send your first request
---

# Create a project

`vaxcer new` creates a directory with the Gradle Wrapper, build files, application entry point, sample controller, and configuration. You can build and run the generated project without the CLI.

## Prepare the CLI

Install JDK 25 and build the CLI from the root of the vaxcer repository.

```bash
./gradlew :vaxcer-cli:installDist
```

In Windows PowerShell, run `.\gradlew.bat :vaxcer-cli:installDist`. Add `vaxcer-cli/build/install/vaxcer/bin` to your `PATH`. Use `vaxcer version` to check the CLI version and `vaxcer help` to list commands. To use the CLI on another computer, build the distribution with `:vaxcer-cli:distZip` and extract the archive there.

## Send the first request

Run these commands in the directory where you keep your projects.

```bash
vaxcer new my-service
cd my-service
./gradlew run
```

In Windows PowerShell, replace the last line with `.\gradlew.bat run`. The first build downloads Gradle and project dependencies. The default app runs without external services.

In another terminal, run `curl http://localhost:8080/hello` or open that address in a browser.

```json
{"message":"Hello, Vaxcer!"}
```

Start the project name with a letter. Use ASCII letters, digits, hyphens, and underscores. If a file or directory already exists with that name, the CLI prints the path and stops. The default package is `com.example`. To change it, pass a dot-separated Kotlin package name to `--package`.

## Select features

Run `vaxcer features` to list features. Separate multiple features with commas.

```bash
vaxcer new orders --package com.example.orders --features postgres,redis,security,openapi,ksp
```

The CLI adds the selected dependencies and sample settings. Configure connections in `src/main/resources/application.toml`.

| Feature | Setup |
| --- | --- |
| `postgres` | Create the `app` database and user in [PostgreSQL](./data/postgresql/), set `DB_PASSWORD`, and uncomment the datasource settings. |
| `redis` | Start [Redis](./redis) and uncomment the Redis settings. |
| `security` | [JWT authentication](./security) is off by default. Configure your issuer, audience, key set URL, and route policies before enabling authentication. |
| `openapi` | After startup, open the [OpenAPI document](./openapi) at `/openapi.json`. |
| `ksp` | [KSP](./ksp) generates Vaxel registration and handler invocation code during compilation. |
