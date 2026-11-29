package ro.upb.traveler

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The texts are Romanian (default) and English, and Romanian uses the comma-below letters, not the cedilla ones. */
class StringsTest {
    private val resources = File("src/commonMain/composeResources")

    private fun names(folder: String): Set<String> =
        Regex("""<string name="([a-z0-9_]+)"""").findAll(File(resources, "$folder/strings.xml").readText()).map { it.groupValues[1] }.toSet()

    @Test
    fun everyTextExistsInBothLanguages() {
        assertTrue(names("values").size > 40)
        assertEquals(names("values"), names("values-en"))
    }

    @Test
    fun romanianUsesCommaBelowLetters() {
        val cedillas = listOf('Ş', 'ş', 'Ţ', 'ţ')
        for (folder in listOf("values", "values-en")) {
            val text = File(resources, "$folder/strings.xml").readText()
            cedillas.forEach { assertTrue(it !in text, "cedilla letter U+${it.code.toString(16)} in $folder") }
        }
        val romanian = File(resources, "values/strings.xml").readText()
        assertTrue('ș' in romanian && 'ț' in romanian, "the Romanian texts use ș and ț")
    }

    @Test
    fun theScanTextsExistInBothLanguages() {
        for (folder in listOf("values", "values-en")) {
            val found = names(folder)
            listOf("scan_error_invalid", "scan_error_too_far", "scan_error_too_far_distance", "scan_wait_location", "scan_permission_settings")
                .forEach { assertTrue(it in found, "$it missing in $folder") }
        }
    }

    @Test
    fun theRouteTextsExistInBothLanguages() {
        for (folder in listOf("values", "values-en")) {
            val found = names(folder)
            listOf(
                "route_button", "route_stops_left", "route_refresh", "route_dismiss", "route_nothing", "route_loading",
                "route_done_title", "route_done_bonus", "route_duration_option", "route_problem_network",
            ).forEach { assertTrue(it in found, "$it missing in $folder") }
        }
    }

    @Test
    fun theFeatureTextsExistInBothLanguages() {
        for (folder in listOf("values", "values-en")) {
            val found = names(folder)
            listOf(
                "feature_unavailable_title", "feature_unavailable_message", "feature_maintenance_title", "feature_maintenance_message",
                "feature_banner_checkin", "feature_banner_routes", "feature_banner_marketplace", "feature_banner_vouchers",
                "feature_banner_profile", "feature_scan_unavailable", "feature_route_unavailable", "feature_checkin_unavailable",
                "scan_error_feature_unavailable",
            ).forEach { assertTrue(it in found, "$it missing in $folder") }
        }
        val romanian = File(resources, "values/strings.xml").readText()
        assertTrue(">Temporar indisponibil<" in romanian && ">În mentenanță<" in romanian)
        assertTrue(">Temporarily unavailable<" in File(resources, "values-en/strings.xml").readText())
    }

    @Test
    fun theAlertTextsExistInBothLanguagesAndTakeTheirArguments() {
        for (folder in listOf("values", "values-en")) {
            val text = File(resources, "$folder/strings.xml").readText()
            listOf("alert_title" to "%1\$s", "alert_points" to "%1\$d", "alert_dismiss" to "").forEach { (name, argument) ->
                val line = Regex("""<string name="$name">(.*)</string>""").find(text)?.groupValues?.get(1)
                assertTrue(line != null && argument in line, "$name missing or without $argument in $folder")
            }
        }
    }
}
