package com.helltar.twitchviewerbot.database

import com.helltar.twitchviewerbot.DatabaseConfig
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.testcontainers.DockerClientFactory
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** One PostgreSQL for all the tests that need it. Without Docker they are skipped, but not in CI. */
internal object TestPostgres {

    private const val IMAGE = "postgres:18.7" // the one in compose.yaml

    private val container by lazy { PostgreSQLContainer(IMAGE).apply { start() } }

    fun createDatabase(name: String): DatabaseConfig {
        assumeTrue(System.getenv("CI") != null || DockerClientFactory.instance().isDockerAvailable, "docker is not available")

        val config = DatabaseConfig(container.host, container.firstMappedPort, name, container.username, container.password)
        config.copy(name = container.databaseName).execute("CREATE DATABASE $name")

        return config
    }
}

internal fun DatabaseConfig.execute(vararg statements: String) =
    connect().use { connection ->
        connection.createStatement().use { statement -> statements.forEach { statement.execute(it) } }
    }

internal fun <T> DatabaseConfig.query(sql: String, map: (ResultSet) -> T): List<T> =
    connect().use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(map(rows)) } }
        }
    }

private fun DatabaseConfig.connect(): Connection =
    DriverManager.getConnection("jdbc:postgresql://$host:$port/$name", user, password)
