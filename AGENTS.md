# DirectRouter agent guide

## Start here

- [Repository map](docs/architecture.md): source entry points, dependencies, contracts, and tests.
- [Contribution conventions](CONTRIBUTING.md) and [technical documentation](docs/README.md).
- [Spanish README](README.md) and [English README](README.en.md) describe the product.

## Change boundaries

- For naming, formatting, or documentation tasks, keep the change behavior-preserving. Do not bundle fixes, feature work, dependency upgrades, dead-code removal, or unrelated refactors.
- Record independently discovered functional defects or improvement candidates in separate issues, with a commit permalink, file and line references, reproducible evidence, and a clear expected result. Verify that no existing issue covers the finding. Distinguish static analysis from a reproduced failure. Follow [SECURITY.md](SECURITY.md) for suspected vulnerabilities; never publish credentials or private diagnostics.
- Keep public identifiers and persistent contracts unchanged unless the task explicitly calls for a migration. This includes package/application IDs, manifest and JNI bindings, Android resource IDs, DataStore keys and stored enum values, build tasks, and automation paths.
- Use PascalCase filenames for Kotlin/Java types, camelCase for functions and properties, snake_case for Android resources, and lowercase kebab-case for documentation under `docs/`. Preserve conventional root filenames.

## Validation

Run from the repository root:

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Use the toolchain in [CONTRIBUTING.md](CONTRIBUTING.md) and the checked-in Gradle wrapper. Check relative documentation links and any changed path references. Inspect the final diff for scope, then verify the [Android CI workflow](.github/workflows/android-build.yml) on the pull request head before merging. State which checks ran, their outcomes, and any environment limitations; do not report unexecuted checks as passed.
