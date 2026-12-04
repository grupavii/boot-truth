## Summary

<!-- Describe what this PR changes and why. -->

## Related Issue

<!-- Fixes #... -->

## BootTruth Quality Checklist

- [ ] `./gradlew check` passes locally on JDK 21+ (including `boot-truth-examples` default & broken profile tests).
- [ ] `boot-truth-diff` remains 100% free of Spring runtime dependencies (`spring-boot-starter`, `spring-context`, web stacks).
- [ ] Zero-false-positive invariant preserved (rules/live checks never fire unless the user explicitly configured the watched property).
- [ ] Only public Spring Boot APIs used (no reflection into private Spring Boot internals).
- [ ] Any new `@AutoConfiguration` class is `public final` and uses verified Spring Boot 4.0 modular package names.
- [ ] Any new `BuiltInRules` entry includes **both** a unit test (`boot-truth-core`) and a real Spring Boot `ApplicationContextRunner` proof test (`boot-truth-junit` or `boot-truth-starter`).
- [ ] Documentation updated (`TRAP_CATALOG.md`, `README.md`, `CHANGELOG.md`) where applicable.
