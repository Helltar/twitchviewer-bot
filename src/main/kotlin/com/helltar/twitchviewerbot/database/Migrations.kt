package com.helltar.twitchviewerbot.database

import com.helltar.twitchviewerbot.database.tables.ChannelsTable
import com.helltar.twitchviewerbot.database.tables.SchemaVersionTable
import com.helltar.twitchviewerbot.database.tables.UserChannelsTable
import com.helltar.twitchviewerbot.database.tables.UsersTable
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.migration.jdbc.MigrationUtils
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.exists
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.vendors.currentDialectMetadata
import java.util.TimeZone

/**
 * Brings the database to the schema of the tables, in one transaction. A new database gets the tables as
 * they are now; an existing one goes through the [steps] it has not had yet, counted in `schema_version`.
 * A schema change is a new step at the end of the list: steps that have run are never edited.
 */
internal object Migrations {

    private val tables = arrayOf(UsersTable, ChannelsTable, UserChannelsTable)

    private val log = KotlinLogging.logger {}

    private val steps: List<Pair<String, JdbcTransaction.() -> Unit>> =
        listOf(
            "channels table, timestamps with time zone, notifications" to { channelsAndTimestamps() }
        )

    fun apply(transaction: JdbcTransaction) = with(transaction) {
        create(SchemaVersionTable)

        // no version yet: a new database, one from before versioning, or one left halfway by a build up to
        // 1.3.4, which committed the tables before the version
        if (SchemaVersionTable.selectAll().empty()) {
            val version =
                when {
                    ChannelsTable.exists() -> 1 // left halfway: those builds had one step, and made the tables as after it
                    UsersTable.exists() -> 0 // from before versioning
                    else -> {
                        create(*tables)
                        steps.size
                    }
                }

            setVersion(version)
        }

        val current = SchemaVersionTable.selectAll().single()[SchemaVersionTable.version]

        check(current <= steps.size) { "the database is at schema version $current, newer than this build's ${steps.size}" }

        steps.drop(current).forEachIndexed { index, (name, step) ->
            val version = current + index + 1
            log.info { "migrating the database to version $version: $name" }
            step()
            setVersion(version)
        }

        // a table changed without a step to go with it. exposed keeps what it read of the schema for the
        // transaction, from before the steps
        currentDialectMetadata.resetCaches()
        val drift = MigrationUtils.statementsRequiredForDatabaseMigration(*tables, withLogs = false)

        if (drift.isNotEmpty())
            log.warn { "the database differs from the tables: ${drift.joinToString("; ")}" }
    }

    /**
     * From the schema the tables had before versioning: `userchannels`, which kept a name per user, becomes
     * `channels` (each channel once, for Twitch ids and stream state) and `user_channels` (who has which).
     * Timestamps had no time zone and were written in the bot's own, the JVM default, and are read back in it.
     */
    private fun JdbcTransaction.channelsAndTimestamps() {
        val zone = TimeZone.getDefault().id.replace("'", "''")

        execAll(
            "ALTER TABLE users ALTER COLUMN updated_at TYPE TIMESTAMP WITH TIME ZONE USING updated_at AT TIME ZONE '$zone'",
            "ALTER TABLE users ALTER COLUMN created_at TYPE TIMESTAMP WITH TIME ZONE USING created_at AT TIME ZONE '$zone'",
            "ALTER TABLE users ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP",
            "ALTER TABLE users ADD COLUMN private_chat_open BOOLEAN DEFAULT FALSE NOT NULL",

            """
            CREATE TABLE channels (
                id SERIAL PRIMARY KEY,
                login VARCHAR(25) NOT NULL,
                twitch_id VARCHAR(32) NULL,
                stream_id VARCHAR(32) NULL,
                last_seen_live_at TIMESTAMP WITH TIME ZONE NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT channels_login_unique UNIQUE (login),
                CONSTRAINT channels_twitch_id_unique UNIQUE (twitch_id)
            )
            """,

            // a name that cannot be a twitch login would only fail every lookup, so it is left behind
            """
            INSERT INTO channels (login, created_at)
            SELECT lower(channel_name), min(created_at) AT TIME ZONE '$zone'
            FROM userchannels
            WHERE lower(channel_name) ~ '^[a-z0-9_]{2,25}$'
            GROUP BY lower(channel_name)
            ORDER BY min(created_at)
            """,

            """
            CREATE TABLE user_channels (
                user_id BIGINT NOT NULL,
                channel_id INT NOT NULL,
                notify BOOLEAN DEFAULT FALSE NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT pk_user_channels PRIMARY KEY (user_id, channel_id),
                CONSTRAINT fk_user_channels_user_id__user_id FOREIGN KEY (user_id)
                    REFERENCES users (user_id) ON DELETE CASCADE ON UPDATE RESTRICT,
                CONSTRAINT fk_user_channels_channel_id__id FOREIGN KEY (channel_id)
                    REFERENCES channels (id) ON DELETE CASCADE ON UPDATE RESTRICT
            )
            """,

            "CREATE INDEX user_channels_channel_id ON user_channels (channel_id)",

            """
            INSERT INTO user_channels (user_id, channel_id, created_at)
            SELECT uc.user_id, c.id, min(uc.created_at) AT TIME ZONE '$zone'
            FROM userchannels uc
            JOIN channels c ON c.login = lower(uc.channel_name)
            GROUP BY uc.user_id, c.id
            """,

            "DROP TABLE userchannels"
        )
    }

    // not SchemaUtils.create: it commits, and a start interrupted after that would leave the migration halfway
    private fun JdbcTransaction.create(vararg tables: Table) {
        SchemaUtils.createStatements(*tables).forEach { exec(it) }
        currentDialectMetadata.resetCaches()
    }

    private fun JdbcTransaction.execAll(vararg statements: String) =
        statements.forEach { exec(it.trimIndent()) }

    private fun setVersion(version: Int) {
        SchemaVersionTable.deleteAll()
        SchemaVersionTable.insert { it[this.version] = version }
    }
}
