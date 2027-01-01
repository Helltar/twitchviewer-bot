package com.helltar.twitchviewerbot.database

import com.helltar.twitchviewerbot.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

object Database {

    // commands, the menu and the background jobs rarely hold a connection at the same moment
    private const val MAX_POOL_SIZE = 4

    private lateinit var database: ExposedDatabase
    private var pool: HikariDataSource? = null

    fun init(config: DatabaseConfig) {
        pool?.close() // the tests start over many times

        val dataSource =
            HikariDataSource(
                HikariConfig().apply {
                    jdbcUrl = "jdbc:postgresql://${config.host}:${config.port}/${config.name}"
                    username = config.user
                    password = config.password
                    maximumPoolSize = MAX_POOL_SIZE
                    poolName = "twitchviewerbot"
                }
            )

        pool = dataSource
        database = ExposedDatabase.connect(dataSource)

        transaction(database) {
            Migrations.apply(this)
        }
    }

    suspend fun <T> dbTransaction(block: JdbcTransaction.() -> T): T =
        withContext(Dispatchers.IO) {
            transaction(database) { block() }
        }
}
