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

## Scenario 2: Healthy vs. Broken Hikari Pool Profile (`boot-truth-examples`)

The [`boot-truth-examples`](../boot-truth-examples) Spring Boot 4 application configures `spring.datasource.hikari.maximum-pool-size=25` and `connection-timeout=5000`.

### Run the automated contract tests (both profiles)

```bash
./gradlew :boot-truth-examples:test
```

### Live startup demo — Default healthy profile (`mode=FAIL`, `live-verification.enabled=true`)

```bash
./gradlew :boot-truth-examples:bootRun \
  --args="--boot-truth.mode=FAIL --boot-truth.live-verification.enabled=true"
```

The application boots cleanly because `DataSourceConfiguration$Hikari` matched and the live `HikariDataSource` has `maximumPoolSize=25` and `connectionTimeout=5000ms`.

### Live startup demo — Broken profile (custom `reportingDataSource` bean)

```bash
./gradlew :boot-truth-examples:bootRun \
  --args="--spring.profiles.active=broken --boot-truth.mode=FAIL --boot-truth.live-verification.enabled=true"
```

**What you will see:**
Startup aborts immediately with `BootTruthStartupFailureException` reporting **both**:
- `BT-JDBC-001` (`OrphanedPropertyGuard`): `DataSourceConfiguration$Hikari` backed off because of `reportingDataSource`.
- `LIVE-JDBC-001` (`LivePropertyVerifier`): live `HikariDataSource` has `maximumPoolSize=10` (expected `25`) and `connectionTimeout=30000ms` (expected `5000ms`).

---

## Scenario 3: All 16 Trap Categories (17 Built-In Rules + 11 Live Checks)

Run the full proof suite across Caffeine/Redis cache fallback, Hikari pool back-off, RSocket WebFlux fragmentation, Kafka concurrency & Virtual Threads, Servlet vs. Reactive Security + Boot 4 split, OTLP/Prometheus Micrometer fallback, R2DBC pooling, RabbitMQ listener factory, Virtual Threads task execution & scheduling (`fixedDelay`), custom Jackson mapper back-off, legacy Jackson 2 bridge / Jackson 2 vs. Jackson 3 mixups, Flyway / Liquibase auto-configuration back-off & missing Boot 4 starters, and `spring-boot-autoconfigure-classic` bridge JAR detection (`BT-CLASSIC-001`):

```bash
./gradlew :boot-truth-junit:test
```
