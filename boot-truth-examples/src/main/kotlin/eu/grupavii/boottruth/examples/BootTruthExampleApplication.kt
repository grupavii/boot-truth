package eu.grupavii.boottruth.examples

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.cache.annotation.EnableCaching

@SpringBootApplication
@EnableCaching
class BootTruthExampleApplication

fun main(args: Array<String>) {
    runApplication<BootTruthExampleApplication>(*args)
}
