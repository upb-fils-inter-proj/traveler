package ro.upb.traveler.map

import kotlin.test.Test
import kotlin.test.assertEquals

class DistanceFormatTest {
    @Test
    fun metres() {
        assertEquals("0 m", DistanceFormat.format(0.4, "ro"))
        assertEquals("49 m", DistanceFormat.format(49.2, "ro"))
        assertEquals("320 m", DistanceFormat.format(322.0, "en"))
        assertEquals("990 m", DistanceFormat.format(994.0, "en"))
    }

    @Test
    fun kilometresUseTheDecimalSeparatorOfTheLanguage() {
        assertEquals("1,2 km", DistanceFormat.format(1234.0, "ro"))
        assertEquals("1.2 km", DistanceFormat.format(1234.0, "en"))
        assertEquals("1,0 km", DistanceFormat.format(996.0, "ro"))
        assertEquals("12,5 km", DistanceFormat.format(12_460.0, "ro"))
    }
}
