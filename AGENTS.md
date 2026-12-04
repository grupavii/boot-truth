# BootTruth — Repository Agent Instructions

## Hard Architectural Rules
1. **Zero Spring runtime bloat in `boot-truth-diff`:** `boot-truth-diff` must never depend on `spring-boot-starter`, `spring-context`, or servlet/web stacks. It is a standalone JSON diff engine + CLI.
2. **Zero false positives in `OrphanedPropertyGuard`:** Never emit a violation if the user did not explicitly configure a property matching the rule's `propertyPrefixes`.
3. **Public Spring Boot APIs only:** Do not rely on reflection into private Spring Boot internals for core condition evaluation—use `ConditionEvaluationReport`, `ConfigurableEnvironment`, and `ApplicationContext`.
4. **Spring Boot 4.0 authentic packages:** Verify every referenced auto-configuration class name against actual Spring Boot 4.0.x modularized packages (`org.springframework.boot.<tech>.autoconfigure.*`), and keep `@AutoConfiguration` classes `public final` (Kotlin default `class` with no `open`).
5. **Paired proof tests:** Every new built-in rule in `BuiltInRules` MUST have both a unit test (false-positive check + violation check) and a real Spring Boot `ApplicationContextRunner` proof test in `boot-truth-junit` or `boot-truth-starter`.

## Before Opening a PR
- Run `./gradlew check` (or `gradlew.bat check` on Windows) with JDK 21+.
- Confirm `boot-truth-examples` passes both default and broken-profile verification tests.
