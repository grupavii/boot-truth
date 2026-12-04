package eu.grupavii.boottruth.examples

import eu.grupavii.boottruth.junit.BootTruthAssertions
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
    ) {
        @Test
        fun `healthy service passes all BootTruth infrastructure contracts`() {
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
                .assertNoSilentCacheFallback()
                .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25, expectedConnectionTimeoutMs = 5_000L)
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
}
