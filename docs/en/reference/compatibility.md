---
description: Compatibility and deprecation rules for public APIs, configuration, modules, and build tools
---

# Compatibility policy

This policy applies only to stable releases published after [its adoption](https://github.com/vaxcer/vaxcer/pull/105). Snapshots can change between builds.

Before upgrading, check the [supported tool versions](../guide/getting-started#compatibility) and the [changelog](./changelog). See the [security policy](https://github.com/vaxcer/vaxcer/blob/main/SECURITY.md) for versions that receive security support.

## Changes by release type

Source compatibility means the same code still compiles. Binary compatibility means an already compiled application can link to the classes and methods in the new library.

| Release | Public Kotlin API | Tools and runtime |
|---|---|---|
| Patch | Preserve source and binary compatibility. Document behavior changes caused by bug fixes in the release notes. | Keep the minimum JDK, Kotlin, and KSP versions. |
| Minor | Preserve binary compatibility for existing calls. If a new overload or other change requires a source edit to disambiguate a call, provide an example. | Announce higher minimum versions in a preceding minor release. |
| Major | Previously announced removals and breaking changes are allowed. Identify what to recompile and how to migrate. | Minimum build and runtime versions can change. |

This policy covers public declarations for applications and extension modules. Kotlin `internal` and private declarations, generated implementation details, and APIs marked experimental in KDoc or the guides can change. If you use KSP, align the library and processor versions and regenerate the code.

## Deprecation and migration

1. When a replacement is available, mark the old declaration with `@Deprecated` and describe the replacement. Supply `ReplaceWith` when the change can be automated.
2. Keep the declaration for at least one minor release after the announcement. Remove it only in a major release after that period.
3. Announce changes to configuration keys, environment variables, and module coordinates at least one minor release in advance. List the old and new names, before and after examples, what happens if both names are used, and when support for the old name ends in the release notes.

A security issue, a risk of data loss, or the end of support for a required tool can require an earlier change. Explain the exception, affected versions, and required action in the release notes.
