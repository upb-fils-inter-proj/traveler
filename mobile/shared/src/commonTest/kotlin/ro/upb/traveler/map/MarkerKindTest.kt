package ro.upb.traveler.map

import ro.upb.traveler.map.MapFixtures.attraction
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkerKindTest {
    @Test
    fun unclaimedAndClaimedHaveDifferentMarkers() {
        assertEquals(MarkerKind.Unclaimed, markerKind(attraction("a"), null))
        assertEquals(MarkerKind.Claimed, markerKind(attraction("a", claimed = true), null))
    }

    @Test
    fun dangerousIsRedWhateverElseIsTrue() {
        assertEquals(MarkerKind.Dangerous, markerKind(attraction("a", danger = true), null))
        assertEquals(MarkerKind.Dangerous, markerKind(attraction("a", danger = true, claimed = true), "a"))
    }

    @Test
    fun theNearbyAttractionIsHighlighted() {
        assertEquals(MarkerKind.Highlighted, markerKind(attraction("a"), "a"))
        assertEquals(MarkerKind.Unclaimed, markerKind(attraction("b"), "a"))
    }

    @Test
    fun closedIsGreyUnlessClaimed() {
        assertEquals(MarkerKind.Closed, markerKind(attraction("a", open = false), null))
        assertEquals(MarkerKind.Claimed, markerKind(attraction("a", open = false, claimed = true), null))
    }
}
