# BootTruth — Runnable Demo Scenarios

All demo scenarios below run locally in seconds with **zero Docker** and **JDK 21+**.

---

## Scenario 1: Boot 3 → Boot 4 `/actuator/conditions` Diff (10-Second Demo)

Compare the included sample snapshots ([`samples/baseline-boot3.json`](../samples/baseline-boot3.json) vs. [`samples/target-boot4.json`](../samples/target-boot4.json)):

```bash
./gradlew :boot-truth-diff:installDist
./boot-truth-diff/build/install/boot-truth-diff/bin/boot-truth-diff \
  samples/baseline-boot3.json \
  samples/target-boot4.json \
  --format markdown \
  --fail-on-regression
```

**What you will see:**
- Exit code `2` (CI gate failure due to regressions/disappearances).
- `DataSourceAutoConfiguration` classified as `RENAMED_IN_BOOT_4` (harmless Boot 4 package relocation).
- `KafkaAutoConfiguration` flagged as `DISAPPEARED_FROM_REPORT` with exact Boot 4 hint (`spring-boot-starter-kafka`).
- `SecurityAutoConfiguration` flagged with `ClassSplitWarning` explaining Boot 4's 3-way split.
- `CaffeineCacheConfiguration` flagged as `REGRESSION_POSITIVE_TO_NEGATIVE` alongside `SimpleCacheConfiguration` activating as `ACTIVATED_NEGATIVE_TO_POSITIVE`.

---

## Scenario 2: Healthy vs. Multi-Trap Spring Boot 4 Profiles (`boot-truth-examples`)

The [`boot-truth-examples`](../boot-truth-examples) Spring Boot 4 application configures healthy Hikari (`maximum-pool-size=25`, `connection-timeout=5000`), Caffeine Cache, Jackson 3 (`SNAKE_CASE`, `non_null`), HTTP Clients (`connect-timeout=2s`, `read-timeout=5s`, `redirects=dont-follow`), Task Execution Pool (`core-size=4`, `max-size=16`, `queue-capacity=200`), Resilience4j (`payments` circuit breaker), live verification (`boot-truth.live-verification.enabled=true`), and `/actuator/boottruth`.

### Run the automated contract tests (all healthy & broken profiles)

```bash
./gradlew :boot-truth-examples:test
```

### Live startup demo — Default healthy profile (`mode=FAIL`)

```bash
./gradlew :boot-truth-examples:bootRun \
  --args="--boot-truth.mode=FAIL"
```

The application boots cleanly and `GET http://localhost:8080/actuator/boottruth` returns `"status": "CLEAN"`.

### Live startup demo — Broken profiles (run individually or combined)

| Profile | Simulated Trap | Caught Rules & Live Checks |
|---|---|---|
| `broken` | Custom `@Bean DataSource` (`reportingDataSource`) | `BT-JDBC-001`, `LIVE-JDBC-001` (`maximumPoolSize=10` vs `25`) |
| `broken-jackson` | Bare `@Bean JsonMapper` | `BT-JACKSON-001`, `LIVE-JACKSON-001` (`SNAKE_CASE` & `non_null` wiped) |
| `broken-httpclient` | Bare `@Bean HttpClientSettings` | `BT-HTTP-001`, `LIVE-HTTP-001` (timeouts & redirects dropped) |
| `broken-resilience4j` | Bare `@Bean CircuitBreakerRegistry` | `BT-R4J-001`, `LIVE-R4J-001` (`payments` breaker reverted to defaults) |
| `broken-vthreads` | `spring.threads.virtual.enabled=true` + legacy task pool + 2 `@Scheduled(fixedDelay)` jobs | `BT-TASK-001`, `LIVE-TASK-001`, `LIVE-SCHED-002` (`spring-framework#31900`) |

Run a single broken profile in `FAIL` mode to abort startup immediately:

```bash
./gradlew :boot-truth-examples:bootRun \
  --args="--spring.profiles.active=broken --boot-truth.mode=FAIL"
```

Or combine all 5 broken profiles in `WARN` mode and inspect `GET http://localhost:8080/actuator/boottruth`:

```bash
./gradlew :boot-truth-examples:bootRun \
  --args="--spring.profiles.active=broken,broken-jackson,broken-httpclient,broken-resilience4j,broken-vthreads --boot-truth.mode=WARN"
```

---

## Scenario 3: Full Trap Proof Suite (45 Built-In Rules + 30 Default / 1 Opt-In Live Checks)

Run the full executable proof suite across all Spring Boot 4 rules and live checks (`CACHE`, `JDBC`, `JPA`, `REDIS`, `MONGO`, `SESSION`, `QUARTZ`, `MAIL`, `GRAPHQL`, `BATCH`, `JMS`, `AMQP`, `RSOCKET`, `KAFKA`, `SEC`, `OAUTH2`, `SSL`, `OBS` / OpenTelemetry, `HTTP`, `R4J`, `R2DBC`, `VTHREADS`, `TASK`, `SCHED`, `JACKSON`, `FLYWAY`, `LIQUIBASE`, and `BT-CLASSIC-001`):

```bash
./gradlew :boot-truth-junit:test
```

---

## Scenario 4: Deterministic Auto-Fix & Harness-Agnostic Agent Remediation Brief (`boot-truth-autofix`)

Preview deterministic Boot 3 → 4 config patches and generate a grounded Markdown remediation brief (with exact `path:line` source locations) for any coding agent:

```bash
./gradlew :boot-truth-autofix:fatJar
java -jar boot-truth-autofix/build/libs/boot-truth-autofix-*-all.jar \
  --project boot-truth-examples \
  --baseline samples/baseline-boot3.json \
  --target samples/target-boot4.json \
  --format agent-prompt \
  --agent-prompt-out build/boot-truth-agent-brief.md
```
