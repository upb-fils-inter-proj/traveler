package ro.upb.traveler.map

/** Attractions around Peleș Castle for the tests of the map logic. */
object MapFixtures {
    const val PELES_LAT = 45.3599
    const val PELES_LON = 25.5427

    val peles = attraction("peles")

    /** A point [meters] north of Peleș Castle. */
    fun northOfPeles(meters: Double): GeoPoint = GeoMath.destination(GeoPoint(PELES_LAT, PELES_LON), 0.0, meters)

    fun attraction(
        id: String,
        latitude: Double = PELES_LAT,
        longitude: Double = PELES_LON,
        open: Boolean = true,
        claimed: Boolean = false,
        danger: Boolean = false,
        dangerRadiusM: Long = if (danger) 100 else 0,
    ) = MapAttraction(
        id = id,
        name = id,
        description = "",
        history = "",
        latitude = latitude,
        longitude = longitude,
        pointValue = 10,
        open = open,
        claimed = claimed,
        dangerFlag = danger,
        dangerMessage = if (danger) "Atenție" else null,
        dangerRadiusM = dangerRadiusM,
        photoPath = null,
    )
}
