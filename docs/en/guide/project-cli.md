---
description: Generate a Gradle project with the vaxcer command and send your first request
---

# Create a Gradle project with the CLI

`vaxcer new` creates a directory with the Gradle Wrapper, build files, an app entry point, a sample controller, a configuration file, and a `README.md`. After that, build and run the app with the Gradle Wrapper. You do not need the CLI.

For Maven, create your project from a [GitHub template](./project-templates).

## Install the CLI {#prepare-the-cli}

Install JDK 25, then run the command for your operating system. If you cannot download the install script or want to use a CLI that you modified, [build it from source](#build-from-source).

::: code-group

```bash [macOS · Linux]
curl -fsSL https://vaxcer.org/install.sh -o vaxcer-install.sh && sh vaxcer-install.sh
```

```powershell [Windows PowerShell]
Invoke-RestMethod -Uri https://vaxcer.org/install.ps1 -ErrorAction Stop | Invoke-Expression
```

:::

On macOS and Linux, the script installs the command as `~/.local/bin/vaxcer`. If the script tells you to update your `PATH`, add `~/.local/bin` to it. On Windows, the script installs the CLI in `%LOCALAPPDATA%\vaxcer\cli\bin` and adds that directory to your user `PATH`. Open a new terminal to use it.

`vaxcer version` prints the CLI version, and `vaxcer help` lists the commands. To update to the latest version, run the install command again.

### Build from source {#build-from-source}

From the root of the vaxcer repository, build the CLI and add its launcher directory to `PATH` in the current terminal.

::: code-group

```bash [macOS · Linux]
./gradlew :vaxcer-cli:installDist
export PATH="$PWD/vaxcer-cli/build/install/vaxcer/bin:$PATH"
```

```powershell [Windows PowerShell]
.\gradlew.bat :vaxcer-cli:installDist
$cliBin = (Resolve-Path '.\vaxcer-cli\build\install\vaxcer\bin').Path
$env:Path = "$cliBin;$env:Path"
```

:::

Generated apps use the vaxcer version shown by `vaxcer version`. If the CLI is a snapshot build, it also adds the [snapshot repository](./getting-started#development-snapshot) to the app. If that version is not published there, [include your local checkout](./getting-started#build-from-source) before you run the app.

## Send the first request

Run these commands in the directory where you keep your projects.

```bash
vaxcer new my-service
cd my-service
./gradlew run
```

In Windows PowerShell, replace the last line with `.\gradlew.bat run`. The first build downloads Gradle and the project dependencies.

In another terminal, run `curl http://localhost:8080/hello` or open that address in a browser.

```json
{"message":"Hello, Vaxcer!"}
```

When you add data classes for JSON requests and responses, annotate them with `@Serializable`. The generated project applies the [serialization plugin](./json).

## Set the name and package

Start the project name with a letter, and use only ASCII letters, digits, hyphens, and underscores. The CLI rejects names reserved by Windows, such as `CON` and `nul`, on every operating system. If a file or directory with the same name already exists, `vaxcer new` prints the path and stops.

The default package is `com.example`. To change it, pass a dot-separated package name to `--package`. The package name cannot start with `java` or `kotlin`.

## Select features

Run `vaxcer features` to list features. Separate multiple features with commas.

```bash
vaxcer new orders --package com.example.orders --features postgres,redis,security,openapi,ksp
```

The CLI adds the dependencies and sample settings for the selected features. Set the connection details in `src/main/resources/profile.toml`.

| Feature | Setup |
| --- | --- |
| `postgres` | Create the `app` database and user in [PostgreSQL](./data/postgresql/), set the `DB_PASSWORD` environment variable, and uncomment the datasource settings. |
| `redis` | Start [Redis](./redis) and uncomment the Redis settings. |
| `security` | [JWT authentication](./security) is off. Set the issuer, audience, key set URL, and route policies, then change `enabled` to `true`. |
| `openapi` | After startup, open the [OpenAPI document](./openapi) at `/openapi.json` and Swagger UI at `/swagger-ui`. |
| `ksp` | No setup is needed. [KSP](./ksp) generates Vaxel registration and handler invocation code during compilation. |
