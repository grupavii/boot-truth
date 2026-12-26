package eu.grupavii.boottruth.core

import org.springframework.aop.support.AopUtils
import org.springframework.batch.core.repository.JobRepository
import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.util.ClassUtils

internal object BatchLiveCheckHelper {

    private const val RESOURCELESS_REPO_CLASS =
        "org.springframework.batch.core.repository.support.ResourcelessJobRepository"

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-batch (and spring-boot-starter-batch-jdbc for JDBC " +
            "persistence in Spring Boot 4), ensure a JDBC DataSource and PlatformTransactionManager are present, " +
            "and avoid @EnableBatchProcessing unless intentionally replacing Spring Boot's Batch auto-configuration."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val violations = mutableListOf<LiveVerificationViolation>()

        // 1. Verify live JobRepository bean exists
        val repositories = LiveCheckSupport.findActiveSingletons(context, JobRepository::class.java)
        if (repositories.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.batch.*",
                expectedValue = ">= 1 JobRepository bean",
                actualValue = "0 JobRepository beans",
                beanName = null,
                description = "spring.batch.* properties are configured, but zero Spring Batch JobRepository beans exist in the live ApplicationContext.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        // 2. Detect silent fallback from JDBC persistence to in-memory ResourcelessJobRepository
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.batch.jdbc")) {
            val (beanName, repo) = LiveCheckSupport.selectPrimaryOrNull(context, repositories, JobRepository::class.java)
                ?: return violations
            val targetClass = AopUtils.getTargetClass(repo)
            if (targetClass.name == RESOURCELESS_REPO_CLASS) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.batch.jdbc.*",
                    expectedValue = "JDBC-backed JobRepository (BatchJdbcAutoConfiguration)",
                    actualValue = "$RESOURCELESS_REPO_CLASS (in-memory, zero persistence)",
                    beanName = beanName,
                    description = "spring.batch.jdbc.* properties are configured, but live JobRepository '$beanName' is ResourcelessJobRepository — Spring Boot 4 requires spring-boot-starter-batch-jdbc (and a DataSource + PlatformTransactionManager without @EnableBatchProcessing) to persist Batch metadata.",
                    remediation = "Add org.springframework.boot:spring-boot-starter-batch-jdbc and ensure BatchJdbcAutoConfiguration is active.",
                    severity = severity,
                )
            }
        }

        // 3. Verify JobLauncherApplicationRunner parity with spring.batch.job.enabled / spring.batch.job.name
        val jobEnabled = BuiltInLiveChecks.resolveProperty(env, configured, "spring.batch.job.enabled")
            ?.trim()?.lowercase()?.toBooleanStrictOrNull()
        val jobName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.batch.job.name")
            ?.trim()?.takeIf { it.isNotEmpty() }

        val runnerCount =
            countBeans(context, "org.springframework.boot.batch.autoconfigure.JobLauncherApplicationRunner") +
                countBeans(context, "org.springframework.boot.autoconfigure.batch.JobLauncherApplicationRunner")

        if (jobEnabled == false && runnerCount > 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.batch.job.enabled",
                expectedValue = "0 JobLauncherApplicationRunner beans (auto-launch disabled)",
                actualValue = "$runnerCount JobLauncherApplicationRunner bean(s) active",
                beanName = null,
                description = "spring.batch.job.enabled=false is configured, but $runnerCount JobLauncherApplicationRunner bean(s) are still registered in the live ApplicationContext.",
                remediation = "Remove manual JobLauncherApplicationRunner bean registrations when disabling startup job execution via spring.batch.job.enabled=false.",
                severity = severity,
            )
        } else if (jobName != null && jobEnabled != false && runnerCount == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.batch.job.name",
                expectedValue = ">= 1 JobLauncherApplicationRunner bean (to launch '$jobName')",
                actualValue = "0 JobLauncherApplicationRunner beans",
                beanName = null,
                description = "spring.batch.job.name='$jobName' is configured, but zero JobLauncherApplicationRunner beans exist in the live ApplicationContext (startup job execution will never run).",
                remediation = "Ensure BatchJobLauncherAutoConfiguration is active and a JobOperator bean is registered.",
                severity = severity,
            )
        }

        return violations
    }

    private fun countBeans(context: ConfigurableApplicationContext, className: String): Int {
        val cl = context.classLoader
        if (!ClassUtils.isPresent(className, cl)) return 0
        return runCatching {
            val clazz = ClassUtils.forName(className, cl)
            context.getBeanNamesForType(clazz).size
        }.getOrDefault(0)
    }

    private fun selectPrimaryRepository(
        context: ConfigurableApplicationContext,
        beans: Map<String, JobRepository>,
    ): Pair<String, JobRepository> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(JobRepository::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary JobRepository beans
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}
