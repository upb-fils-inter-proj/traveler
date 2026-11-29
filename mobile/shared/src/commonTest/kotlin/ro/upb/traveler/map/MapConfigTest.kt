package ro.upb.traveler.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapConfigTest {
    @Test
    fun styleIsAnHttpsUrlThatIsNotTheOpenStreetMapTileServer() {
        assertTrue(MapConfig.styleUrl.startsWith("https://"))
        assertTrue("tile.openstreetmap.org" !in MapConfig.styleUrl)
    }

    @Test
    fun mapStartsOverSinaia() {
        assertEquals(45.35, MapConfig.SINAIA_LATITUDE)
        assertEquals(25.55, MapConfig.SINAIA_LONGITUDE)
        assertEquals(14.0, MapConfig.INITIAL_ZOOM)
    }
}
