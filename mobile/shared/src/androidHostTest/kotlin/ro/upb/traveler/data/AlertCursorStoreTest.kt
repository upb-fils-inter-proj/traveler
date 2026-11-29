package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlertCursorStoreTest {
    private fun store(): AlertCursorStore {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        return AlertCursorStore(TravelerDatabase(driver))
    }

    @Test
    fun startsEmptyAndKeepsTheLastValue() {
        val store = store()
        assertNull(store.load("u1"))
        store.save("u1", "2026-11-29T10:00:00Z")
        store.save("u1", "2026-11-29T10:00:15Z")
        assertEquals("2026-11-29T10:00:15Z", store.load("u1"))
    }

    @Test
    fun theValueOfAnotherUserIsNotReturned() {
        val store = store()
        store.save("u1", "T")
        assertNull(store.load("u2"))
        store.save("u2", "T2")
        assertNull(store.load("u1"))
    }

    @Test
    fun clearDeletesIt() {
        val store = store()
        store.save("u1", "T")
        store.clear()
        assertNull(store.load("u1"))
    }
}
