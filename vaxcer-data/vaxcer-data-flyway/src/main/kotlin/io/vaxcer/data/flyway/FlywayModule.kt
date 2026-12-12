package io.vaxcer.data.flyway

import io.r2dbc.spi.ConnectionFactoryOptions
import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.data.DatabaseProperties
import org.flywaydb.core.Flyway
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/** Applies Flyway migrations during container startup when `vaxcer.data.flyway.enabled` is true. */
public class FlywayModule : VaxcerModule {
    override val name: String = "data-flyway"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (environment.property<Boolean>("vaxcer.data.flyway.enabled") != true) return
        container.register(VaxelDefinition("flyway", Flyway::class, source = "vaxcer-data-flyway") {
            val settings = environment.bind<FlywayProperties>("vaxcer.data.flyway")
            val datasource = environment["vaxcer.data.datasource.url"]?.let {
                environment.bind<DatabaseProperties>("vaxcer.data.datasource")
            }
            val options = datasource?.connectionOptions()
            Flyway.configure().apply {
                dataSource(
                    settings.resolveJdbcUrl(datasource?.url, options),
                    settings.username ?: options?.getValue(ConnectionFactoryOptions.USER)?.toString(),
                    settings.password ?: options?.getValue(ConnectionFactoryOptions.PASSWORD)?.toString(),
                )
                settings.defaultSchema?.let { defaultSchema(it) }
                settings.locations?.let {
                    require(it.isNotEmpty() && it.none(String::isBlank)) { "Specify at least one nonblank Flyway location" }
                    locations(*it.toTypedArray())
                }
            }.load().also { it.migrate() }
        })
    }
}

internal class FlywayProperties(
    val jdbcUrl: String? = null,
    val username: String? = null,
    val password: String? = null,
    val defaultSchema: String? = null,
    val locations: List<String>? = null,
) {
    fun resolveJdbcUrl(datasourceUrl: String?, options: ConnectionFactoryOptions?): String {
        if (jdbcUrl != null) {
            require(jdbcUrl.startsWith("jdbc:")) { "vaxcer.data.flyway.jdbc-url must be a JDBC URL" }
            return jdbcUrl
        }
        require(datasourceUrl != null && options != null) { "Set vaxcer.data.datasource.url or vaxcer.data.flyway.jdbc-url to run Flyway" }
        // JDBC drivers have their own TLS, failover, and query options. Translate only a plain network URL.
        val target = try {
            URI(datasourceUrl.substringAfter(':'))
        } catch (_: URISyntaxException) {
            null
        }
        require((datasourceUrl.startsWith("r2dbc:") || datasourceUrl.startsWith("jdbc:")) && target != null &&
            target.scheme in setOf("postgresql", "mysql", "mariadb") && target.host != null &&
            target.rawQuery == null && target.rawFragment == null) {
            "Set vaxcer.data.flyway.jdbc-url explicitly for datasource URLs with driver-specific syntax or options"
        }
        val database = options.getValue(ConnectionFactoryOptions.DATABASE)?.toString()
            ?: if (target.scheme == "postgresql") options.getValue(ConnectionFactoryOptions.USER)?.toString().orEmpty() else ""
        val path = if (target.scheme == "mariadb") {
            // MariaDB Connector/J reads the database name verbatim, up to the first '?'.
            require('?' !in database) { "Set vaxcer.data.flyway.jdbc-url explicitly for a MariaDB database name containing '?'" }
            database
        } else {
            // PostgreSQL and MySQL JDBC drivers decode the path with form URL encoding.
            URLEncoder.encode(database, Charsets.UTF_8).replace("+", "%20")
        }
        return "jdbc:${target.scheme}://${target.rawAuthority.substringAfterLast('@')}/$path"
    }
}
