package com.helltar.twitchviewerbot.database

import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction

/**
 * The schema changes `createMissingTablesAndColumns` cannot make: it only adds. Every step checks whether
 * it is still needed, so all of them run on every start, before the tables are brought up to date.
 */
internal object Migrations {

    suspend fun apply(transaction: R2dbcTransaction) {
        transaction.renameUserChannels()
    }

    // the table used to take its name from its class; its sequence and constraints are renamed with it to
    // what exposed calls them for a table created as user_channels, so an old database and a new one match
    private suspend fun R2dbcTransaction.renameUserChannels() =
        exec(
            """
            DO $$
            BEGIN
                IF to_regclass('public.userchannels') IS NOT NULL AND to_regclass('public.user_channels') IS NULL THEN
                    ALTER TABLE userchannels RENAME TO user_channels;
                    ALTER SEQUENCE userchannels_id_seq RENAME TO user_channels_id_seq;
                    ALTER TABLE user_channels RENAME CONSTRAINT userchannels_pkey TO user_channels_pkey;
                    ALTER TABLE user_channels RENAME CONSTRAINT userchannels_user_id_channel_name_unique TO user_channels_user_id_channel_name_unique;
                    ALTER TABLE user_channels RENAME CONSTRAINT fk_userchannels_user_id__user_id TO fk_user_channels_user_id__user_id;
                END IF;
            END
            $$
            """.trimIndent()
        )
}
