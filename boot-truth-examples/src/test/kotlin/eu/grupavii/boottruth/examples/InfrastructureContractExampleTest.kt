package eu.grupavii.boottruth.examples

import eu.grupavii.boottruth.junit.BootTruthAssertions
import eu.grupavii.boottruth.starter.BootTruthEndpoint
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestConstructor

class InfrastructureContractExampleTest {

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class HealthyProductionWiringTest(
        private val context: ConfigurableApplicationContext,
        private val bootTruthEndpoint: BootTruthEndpoint,
    ) {
        @Test
        fun `healthy service passes all BootTruth infrastructure contracts and reports CLEAN on actuator boottruth`() {
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
                .assertNoClassicBridgeJars()
                .assertNoSilentCacheFallback()
                .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25, expectedConnectionTimeoutMs = 5_000L)

            val diagnostics = bootTruthEndpoint.diagnostics()
            assertThat(diagnostics.status).isEqualTo("CLEAN")
            assertThat(diagnostics.summary.totalViolations).isEqualTo(0)
            assertThat(diagnostics.liveVerification.enabled).isTrue()
            assertThat(diagnostics.liveVerification.evaluatedChecks).isGreaterThan(0)
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class BrokenProfileTrapTest(
        private val context: ConfigurableApplicationContext,
    ) {
        @Test
        fun `broken profile silently drops Hikari pool size and BootTruth catches it`() {
            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("BT-JDBC-001")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-JDBC-001")
                .hasMessageContaining("25")
                .hasMessageContaining("10")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertHikariPoolConfigApplied(expectedMaxPoolSize = 25)
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("maximumPoolSize=25")
                .hasMessageContaining("10")
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken-jackson")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class BrokenJacksonProfileTrapTest(
        private val context: ConfigurableApplicationContext,
    ) {
        @Test
        fun `broken-jackson profile silently wipes spring jackson settings and BootTruth catches it`() {
            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("BT-JACKSON-001")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-JACKSON-001")
                .hasMessageContaining("SNAKE_CASE")
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken-httpclient")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class BrokenHttpClientProfileTrapTest(
        private val context: ConfigurableApplicationContext,
    ) {
        @Test
        fun `broken-httpclient profile silently drops spring http clients timeouts and redirects`() {
            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("BT-HTTP-001")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-HTTP-001")
                .hasMessageContaining("connect-timeout")
                .hasMessageContaining("read-timeout")
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken-resilience4j")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class BrokenResilience4jProfileTrapTest(
        private val context: ConfigurableApplicationContext,
    ) {
        @Test
        fun `broken-resilience4j profile silently reverts payments circuit breaker thresholds to defaults`() {
            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("BT-R4J-001")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-R4J-001")
                .hasMessageContaining("payments")
                .hasMessageContaining("65")
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken-vthreads")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class BrokenVirtualThreadsProfileTrapTest(
        private val context: ConfigurableApplicationContext,
    ) {
        @Test
        fun `broken-vthreads profile catches orphaned task pool and fixedDelay serialization trap`() {
            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("BT-TASK-001")

            assertThatThrownBy {
                BootTruthAssertions.verify(context).assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-TASK-001")
                .hasMessageContaining("LIVE-SCHED-002")
        }
    }

    @Nested
    @SpringBootTest(classes = [BootTruthExampleApplication::class])
    @ActiveProfiles("broken", "broken-jackson", "broken-httpclient", "broken-resilience4j", "broken-vthreads")
    @TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
    inner class MultiTrapActuatorVisibilityTest(
        private val bootTruthEndpoint: BootTruthEndpoint,
    ) {
        @Test
        fun `actuator boottruth surfaces all five orphaned rules and six live checks together in one report`() {
            val diagnostics = bootTruthEndpoint.diagnostics()

            assertThat(diagnostics.status).isEqualTo("ERROR")
            assertThat(diagnostics.orphanedProperties.violations.map { it.ruleId })
                .containsExactlyInAnyOrder(
                    "BT-JDBC-001",
                    "BT-JACKSON-001",
                    "BT-HTTP-001",
                    "BT-R4J-001",
                    "BT-TASK-001",
                )
            assertThat(diagnostics.liveVerification.violations.map { it.checkId }.distinct())
                .containsExactlyInAnyOrder(
                    "LIVE-JDBC-001",
                    "LIVE-JACKSON-001",
                    "LIVE-HTTP-001",
                    "LIVE-R4J-001",
                    "LIVE-TASK-001",
                    "LIVE-SCHED-002",
                )
        }
    }
}
