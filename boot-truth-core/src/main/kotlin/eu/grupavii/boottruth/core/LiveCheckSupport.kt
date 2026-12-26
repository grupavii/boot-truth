package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.VirtualThreadTaskExecutor
import org.springframework.util.ClassUtils
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Shared internal utilities for BootTruth live property checks:
 * - Non-intrusive singleton bean discovery (never instantiates `@Lazy`, `prototype`, or `@RequestScope` beans)
 * - Primary bean resolution (avoiding arbitrary random picks across multiple non-primary beans)
 * - Safe AOP / DataSource proxy unwrapping
 * - Safe virtual-thread offloading when invoked from WebFlux Reactor non-blocking threads
 * - Shared violation factory & virtual-thread executor detection
 */
internal object LiveCheckSupport {

    /**
     * Returns already-created singleton beans of [type] without instantiating `@Lazy`,
     * `prototype`, `@RequestScope`, or `@SessionScope` beans.
     */
    fun <T : Any> findActiveSingletons(
        context: ConfigurableApplicationContext,
        type: Class<T>,
    ): Map<String, T> = runCatching {
        context.getBeansOfType(type, /* includeNonSingletons = */ false, /* allowEagerInit = */ false)
    }.getOrDefault(emptyMap())

    /**
     * Resolves the primary bean when [beans] has 1 entry or a unique `@Primary` / single-candidate
     * bean in [context]. Returns `null` when multiple non-primary beans exist (to avoid
     * non-deterministic false positives across `@Qualifier`-selected beans).
     */
    fun <T : Any> selectPrimaryOrNull(
        context: ConfigurableApplicationContext,
        beans: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T>? {
        if (beans.isEmpty()) return null
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        return try {
            val primary = context.getBean(type)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) {
                matched.key to matched.value
            } else {
                null
            }
        } catch (_: BeansException) {
            null
        }
    }

    /**
     * Resolves a singleton bean by preferred name if present, else falls back to [selectPrimaryOrNull].
     */
    fun <T : Any> selectPreferredOrPrimary(
        context: ConfigurableApplicationContext,
        beans: Map<String, T>,
        type: Class<T>,
        preferredBeanName: String,
    ): Pair<String, T>? {
        beans[preferredBeanName]?.let { return preferredBeanName to it }
        return selectPrimaryOrNull(context, beans, type)
    }

    fun countBeansOfClass(context: ConfigurableApplicationContext, className: String): Int {
        val cl = context.classLoader
        if (!ClassUtils.isPresent(className, cl)) return 0
        return runCatching {
            val clazz = ClassUtils.forName(className, cl)
            context.getBeanNamesForType(clazz, /* includeNonSingletons = */ false, /* allowEagerInit = */ false).size
        }.getOrDefault(0)
    }

    fun isVirtualThreadExecutor(executor: Executor?): Boolean = when (executor) {
        null -> false
        is VirtualThreadTaskExecutor -> true
        is SimpleAsyncTaskExecutor -> {
            val hasVirtualFactory = runCatching {
                executor.threadFactory?.newThread { }?.isVirtual == true
            }.getOrDefault(false)
            if (hasVirtualFactory) {
                true
            } else {
                runCatching {
                    org.springframework.beans.DirectFieldAccessor(executor)
                        .getPropertyValue("virtualThreadDelegate") != null
                }.getOrDefault(false)
            }
        }
        else -> false
    }

    fun isOnNonBlockingReactorThread(): Boolean =
        Thread.currentThread().javaClass.interfaces.any { it.name == "reactor.core.scheduler.NonBlocking" } ||
            Thread.currentThread().name.startsWith("reactor-http-") ||
            Thread.currentThread().name.startsWith("parallel-")

    /**
     * Executes a blocking probe safely even when invoked on a WebFlux Netty / Reactor
     * non-blocking thread by offloading to a short-lived Java 21 virtual thread.
     */
    fun <T> runBlockingSafely(timeoutSeconds: Long = 5L, block: () -> T): T {
        if (!isOnNonBlockingReactorThread()) {
            return block()
        }
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        return try {
            executor.submit(Callable { block() }).get(timeoutSeconds, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String?,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
        remediation: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = remediation,
        severity = severity,
    )
}
