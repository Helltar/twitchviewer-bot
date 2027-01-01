package com.helltar.twitchviewerbot.database

import com.helltar.twitchviewerbot.DatabaseConfig
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MigrationsTest {

    // the tables as they were before `schema_version`
    private fun legacyDatabase(name: String): DatabaseConfig =
        TestPostgres.createDatabase(name).apply {
            execute(
                """
                CREATE TABLE users (
                    user_id BIGINT PRIMARY KEY,
                    first_name VARCHAR(64) NOT NULL,
                    username VARCHAR(32) NULL,
                    language_code VARCHAR(20) NULL,
                    clip_duration INT DEFAULT 30 NOT NULL,
                    updated_at TIMESTAMP NULL,
                    created_at TIMESTAMP NOT NULL
                )
                """,
                """
                CREATE TABLE userchannels (
                    id SERIAL PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    channel_name VARCHAR(50) NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    CONSTRAINT fk_userchannels_user_id__user_id FOREIGN KEY (user_id)
                        REFERENCES users (user_id) ON DELETE CASCADE ON UPDATE RESTRICT
                )
                """,
                "INSERT INTO users VALUES (1, 'one', NULL, 'uk', 60, NULL, '2026-07-01 12:00:00'), (2, 'two', NULL, NULL, 30, NULL, '2026-07-01 12:00:00')",
                """
                INSERT INTO userchannels (user_id, channel_name, created_at) VALUES
                    (1, 'Emiru', '2026-07-02 12:00:00'),
                    (1, 'emiru', '2026-07-03 12:00:00'),
                    (2, 'EMIRU', '2026-07-04 12:00:00'),
                    (2, 'not a login', '2026-07-04 12:00:00')
                """
            )
        }

    private fun DatabaseConfig.version() =
        query("SELECT version FROM schema_version") { it.getInt(1) }

    private fun DatabaseConfig.lists() =
        query("SELECT user_id, login FROM user_channels JOIN channels ON channel_id = id ORDER BY user_id, login") {
            it.getLong(1) to it.getString(2)
        }

    @Test
    fun `the lists of an old database move over, one channel for every spelling of a name`() {
        val config = legacyDatabase("legacy")
        Database.init(config)

        assertEquals(listOf(1L to "emiru", 2L to "emiru"), config.lists())
        assertEquals(listOf(60, 30), config.query("SELECT clip_duration FROM users ORDER BY user_id") { it.getInt(1) })
        assertEquals(listOf(1), config.version())

        val added = LocalDateTime.of(2026, 7, 2, 12, 0).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals(added, config.query("SELECT created_at FROM channels") { it.getObject(1, OffsetDateTime::class.java).toInstant() }.single())
    }

    @Test
    fun `a second start changes nothing`() {
        val config = legacyDatabase("restarted")
        repeat(2) { Database.init(config) }

        assertEquals(listOf(1L to "emiru", 2L to "emiru"), config.lists())
        assertEquals(listOf(1), config.version())
    }

    // what a start killed between creating the tables and writing the version left behind
    @Test
    fun `a start interrupted before the version was written is completed by the next`() {
        val new = TestPostgres.createDatabase("interrupted_new").also { Database.init(it) }
        new.execute("DELETE FROM schema_version")
        Database.init(new)

        val legacy = legacyDatabase("interrupted_legacy")
        legacy.execute("CREATE TABLE schema_version (version INT PRIMARY KEY)")
        Database.init(legacy)

        assertEquals(listOf(1), new.version())
        assertEquals(listOf(1), legacy.version())
        assertEquals(listOf(1L to "emiru", 2L to "emiru"), legacy.lists())
    }

    @Test
    fun `a migrated database has the schema of a new one`() {
        val migrated = legacyDatabase("migrated").also { Database.init(it) }
        val new = TestPostgres.createDatabase("new").also { Database.init(it) }

        assertEquals(new.schema(), migrated.schema())
    }

    @Test
    fun `a database newer than the build stops the start`() {
        val config = TestPostgres.createDatabase("newer").also { Database.init(it) }
        config.execute("UPDATE schema_version SET version = 1000")

        assertContains(assertFailsWith<IllegalStateException> { Database.init(config) }.message.orEmpty(), "newer than this build")
    }

    private fun DatabaseConfig.schema(): List<String> =
        query(
            """
            SELECT concat_ws(' ', table_name, column_name, data_type, character_maximum_length, is_nullable, column_default)
            FROM information_schema.columns WHERE table_schema = 'public'
            UNION ALL
            SELECT concat_ws(' ', conrelid::regclass, conname, pg_get_constraintdef(oid))
            FROM pg_constraint WHERE connamespace = 'public'::regnamespace
            UNION ALL
            SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'
            ORDER BY 1
            """
        ) { it.getString(1) }
}
