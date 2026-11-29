package ro.upb.traveler.market

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarketStateTest {
    @Test
    fun affordableRewardHasNoMissingPoints() {
        val r = reward("a", 150)
        assertEquals(0, r.missingPoints(150))
        assertEquals(0, r.missingPoints(400))
        assertTrue(r.isAffordable(150))
    }

    @Test
    fun missingPointsAreTheDifferenceBetweenCostAndBalance() {
        val r = reward("a", 150)
        assertEquals(1, r.missingPoints(149))
        assertEquals(150, r.missingPoints(0))
        assertFalse(r.isAffordable(149))
    }

    @Test
    fun balanceAfterIsBalanceMinusCost() {
        assertEquals(50, reward("a", 150).balanceAfter(200))
        assertEquals(0, reward("a", 150).balanceAfter(150))
    }

    @Test
    fun aStoreIsChosenOnlyWhenThereAreSeveral() {
        val one = reward("a", 10, listOf(store("p1")))
        val two = reward("b", 10, listOf(store("p1"), store("p2")))
        val none = reward("c", 10, emptyList())
        assertFalse(one.needsStoreChoice)
        assertEquals("p1", one.singleStore?.partnerId)
        assertTrue(two.needsStoreChoice)
        assertNull(two.singleStore)
        assertFalse(none.needsStoreChoice)
        assertNull(none.singleStore)
    }

    @Test
    fun voucherStatusFollowsTheBackendAndTheClock() {
        val expires = parseInstantMillis("2026-12-31T10:00:00Z")!!
        assertEquals(VoucherStatus.Issued, voucher().statusAt(expires - 1))
        // It expired while the list was open.
        assertEquals(VoucherStatus.Expired, voucher().statusAt(expires))
        assertEquals(VoucherStatus.Used, voucher(status = "used", usedAt = "2026-12-02T10:00:00Z").statusAt(0))
        assertEquals(VoucherStatus.Expired, voucher(status = "expired").statusAt(0))
        // Unknown status and an issued voucher without token are not shown as usable.
        assertEquals(VoucherStatus.Expired, voucher(status = "weird").statusAt(0))
        assertEquals(VoucherStatus.Expired, voucher(token = null).statusAt(0))
    }

    @Test
    fun datesAreShownInTheGivenZone() {
        val utc = TimeZone.UTC
        val bucharest = TimeZone.of("Europe/Bucharest")
        assertEquals("01.12.2026 10:15", formatDateTime("2026-12-01T10:15:30Z", utc))
        assertEquals("01.12.2026 12:15", formatDateTime("2026-12-01T10:15:30Z", bucharest))
        // Midnight in Bucharest is already the next day.
        assertEquals("02.01.2027", formatDate("2027-01-01T22:30:00Z", bucharest))
        assertEquals("not a date", formatDateTime("not a date", utc))
        assertNull(parseInstantMillis("nope"))
    }
}
