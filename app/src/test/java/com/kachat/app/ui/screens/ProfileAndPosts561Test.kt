package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bios' links, a profile link's names and a slide back (iOS 0cfb9cd4, 5f571d4d, f4e704f4). */
class ProfileAndPosts561Test {

    private fun links(bio: String) = profileBioLinks(bio).map { bio.substring(it.range) to it.uri }

    @Test
    fun `a bio links the web and email, without the punctuation after them`() {
        assertEquals(
            listOf("kaspa.org" to "https://kaspa.org", "https://example.com/a" to "https://example.com/a", "me@example.com" to "mailto:me@example.com"),
            links("Building kaspa.org, (https://example.com/a) and me@example.com."),
        )
    }

    @Test
    fun `no other app's scheme looks like a link`() {
        assertEquals(emptyList<Pair<String, String>>(), links("tel:+15551234567 intent://scan kachat://share/abc just words"))
    }

    @Test
    fun `your own name for them comes first, with the username under it`() {
        assertEquals(ProfileCardNames("Bob", "@bob"), profileCardNames("Bob", "bob", "kaspa:q...x"))
        assertEquals(ProfileCardNames("@bob", null), profileCardNames(null, "bob", "bob"))
        assertEquals(ProfileCardNames("Bob", null), profileCardNames("Bob", null, "Bob"))
        assertEquals(ProfileCardNames("kaspa:q...x", null), profileCardNames(" ", "", "kaspa:q...x"))
    }

    @Test
    fun `only a slide more sideways than up or down is one`() {
        assertTrue(isSidewaysSlide(40f, 10f, 18f))
        assertTrue(isSidewaysSlide(-40f, 10f, 18f))
        assertFalse(isSidewaysSlide(10f, 0f, 18f))
        assertFalse(isSidewaysSlide(40f, 60f, 18f))
    }
}
