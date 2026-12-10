package com.helltar.twitchviewerbot.database.tables

import org.jetbrains.exposed.v1.core.Table

/** One row: how many of the steps in `Migrations` the database has been through. */
object SchemaVersionTable : Table("schema_version") {

    val version = integer("version")

    override val primaryKey = PrimaryKey(version)
}
