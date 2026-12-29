package com.kachat.app

import com.kachat.app.ui.screens.AppLanguage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every language K offers is one a phone can really show (found 2026-12-29, checking iPhone 907f6d6c's language crash). */
class LanguageFoldersTest {
    private val app = listOf(File("app"), File(".")).first { File(it, "src/main/res").isDirectory }
    private val res = File(app, "src/main/res")

    private fun folder(tag: String): String = when (tag) {
        "en" -> "values"
        // Android still looks these two up under their old codes
        "he" -> "values-iw"
        "id" -> "values-in"
        else -> if ('-' in tag) "values-b+" + tag.replace("-", "+") else "values-$tag"
    }

    @Test
    fun `each language's texts are where Android looks for them`() {
        val english = File(res, "values").list().orEmpty().filter { it.startsWith("strings") }.toSet()
        AppLanguage.entries.mapNotNull { it.tag }.forEach { tag ->
            val texts = File(res, folder(tag)).list().orEmpty()
            assertTrue("$tag has no texts in ${folder(tag)}", texts.any { it.startsWith("strings") && it in english })
        }
    }

    @Test
    fun `no texts are filed under a code Android never looks up`() {
        val lost = File(app, "src").listFiles().orEmpty()
            .flatMap { File(it, "res").list().orEmpty().toList() }
            .filter { name -> name.split('-').drop(1).firstOrNull() in listOf("he", "id", "yi") }
        assertEquals(emptyList<String>(), lost)
    }

    @Test
    fun `Play sends every language, not only the phone's`() {
        val gradle = File(app, "build.gradle.kts").readText()
        assertTrue(Regex("""language\s*\{\s*enableSplit\s*=\s*false\s*\}""").containsMatchIn(gradle))
        assertFalse(gradle.contains("enableSplit = true"))
    }
}
