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
}
