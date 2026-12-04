package eu.grupavii.boottruth.examples

import com.zaxxer.hikari.HikariDataSource
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import javax.sql.DataSource

/**
 * Activated under `--spring.profiles.active=broken` to demonstrate the classic
 * custom DataSource trap: defining a bare DataSource causes DataSourceConfiguration.Hikari
 * to back off, silently dropping `spring.datasource.hikari.maximum-pool-size=25` back to 10.
 */
@Configuration
@Profile("broken")
class BrokenDataSourceConfig {

    @Bean
    fun reportingDataSource(): DataSource =
        DataSourceBuilder.create()
            .type(HikariDataSource::class.java)
            .url("jdbc:h2:mem:reporting")
            .build()
}
