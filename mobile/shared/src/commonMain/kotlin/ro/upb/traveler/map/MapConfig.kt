package ro.upb.traveler.map

import ro.upb.traveler.BuildConfig

/** Where the map starts and which style it loads. */
object MapConfig {
    /**
     * Style JSON of the base map. Set at build time with -Ptraveler.mapStyleUrl or the
     * TRAVELER_MAP_STYLE_URL environment variable. The default is OpenFreeMap (OpenStreetMap data).
     */
    val styleUrl: String = BuildConfig.MAP_STYLE_URL

    /** Centre of Sinaia. */
    const val SINAIA_LATITUDE = 45.3500
    const val SINAIA_LONGITUDE = 25.5500
    const val INITIAL_ZOOM = 14.0

    /** Page that explains the licence of the map data. */
    const val COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
}
