package ro.upb.traveler.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import ro.upb.traveler.db.TravelerDatabase

class IosDatabaseDriverFactory : DatabaseDriverFactory {
    override fun createDriver(): SqlDriver = NativeSqliteDriver(TravelerDatabase.Schema, DATABASE_NAME)
}
