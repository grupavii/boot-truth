# Contributing to BootTruth

Thank you for helping make Spring Boot 3 & 4 upgrades and runtime configuration safer and more deterministic!

---

## Prerequisites

- **JDK 21+** (CI runs against Temurin 21 and 25)
- No Docker, database, or external broker is required — the entire test suite runs offline using `ApplicationContextRunner`, H2, and R2DBC H2.

### Verify your local setup

```bash
./gradlew check
```

On Windows:

```powershell
.\gradlew.bat check
```

---

## Architectural Guardrails (Required for All PRs)

Every pull request must uphold BootTruth's five core architectural rules:

1. **Zero Spring runtime bloat in `boot-truth-diff`:** `boot-truth-diff` is a standalone JSON diff engine and CLI. It must **never** depend on `spring-boot-starter`, `spring-context`, or servlet/web stacks.
2. **Zero false positives:** Neither `OrphanedPropertyGuard` nor `LivePropertyCheck` may ever emit a violation if the user did not explicitly configure the watched property prefix (or explicitly disabled the feature via `*.enabled=false`).
3. **Public Spring Boot APIs only:** Do not rely on reflection into private Spring Boot internals for condition evaluation or live startup verification — use `ConditionEvaluationReport`, `ConfigurableEnvironment`, `ApplicationContext`, and public bean getters.
4. **Spring Boot 4.0 authentic packages:** Verify every auto-configuration class name against actual Spring Boot 4.0.x modularized packages (`org.springframework.boot.<tech>.autoconfigure.*`), and keep `@AutoConfiguration` classes `public final` (Kotlin default `class`, never `open`).
5. **Paired proof tests:** Every new built-in rule in `BuiltInRules` **must** ship with:
   - a unit test in `boot-truth-core` (`OrphanedPropertyGuardTest`) covering both the zero-false-positive case and the violation case, **and**
   - a real Spring Boot `ApplicationContextRunner` proof test in `boot-truth-junit` (or `boot-truth-starter`) demonstrating the exact silent trap and its deterministic fix.

---

## Proposing or Adding a New Built-In Rule

Hit a silent Spring Boot 3 or 4 `@Conditional` trap not yet listed in [`TRAP_CATALOG.md`](TRAP_CATALOG.md)?

1. **Open an issue** using the **New Built-In Rule Proposal** template with a minimal `application.yml` snippet and the condition back-off behavior.
2. **Add the rule** in [`boot-truth-core/.../BuiltInRules.kt`](boot-truth-core/src/main/kotlin/eu/grupavii/boottruth/core/BuiltInRules.kt) using a stable rule ID (`BT-<DOMAIN>-<NNN>`).
   - If the feature can be explicitly disabled (e.g., `*.enabled=false`), set `disabledWhenPropertyValues`.
   - If the rule only applies when a flag is explicitly enabled (e.g., `spring.threads.virtual.enabled=true`), set `requiredPropertyValues`.
3. **Optional live check:** If the trap can also be verified directly on live bean getters without adding runtime transitive dependencies (`compileOnly` + `ClassUtils.isPresent(...)`), add a matching `LIVE-<DOMAIN>-<NNN>` check in [`BuiltInLiveChecks.kt`](boot-truth-core/src/main/kotlin/eu/grupavii/boottruth/core/BuiltInLiveChecks.kt).
4. **Add paired proof tests** (unit test + `ApplicationContextRunner` proof test).
5. **Update documentation:** Add the trap to [`TRAP_CATALOG.md`](TRAP_CATALOG.md) and the rule table in [`README.md`](README.md).

---

## Commit & Pull Request Conventions

- Use [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`, `test:`).
- Ensure `./gradlew check` passes cleanly and `boot-truth-examples` passes both `default` and `broken` profile contract tests.
- Keep Java + Kotlin ergonomics intact: annotate public factory methods and defaulted constructors with `@JvmStatic` / `@JvmOverloads` where appropriate.
