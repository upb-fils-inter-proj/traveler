package ro.upb.traveler.data

import app.cash.sqldelight.db.SqlDriver
import ro.upb.traveler.db.TravelerDatabase

/** Creates the SQLite driver of the platform: AndroidDatabaseDriverFactory or IosDatabaseDriverFactory. */
fun interface DatabaseDriverFactory {
    fun createDriver(): SqlDriver
}

const val DATABASE_NAME = "traveler.db"

fun createDatabase(driverFactory: DatabaseDriverFactory): TravelerDatabase = TravelerDatabase(driverFactory.createDriver())
