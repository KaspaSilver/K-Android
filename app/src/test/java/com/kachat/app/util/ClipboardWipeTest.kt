package com.kachat.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardWipeTest {
    @Test
    fun `a clip Android hides from the app is wiped, as the app is in the background`() {
        assertTrue(shouldWipeClip(null))
    }

    @Test
    fun `the app's own secret is wiped`() {
        assertTrue(shouldWipeClip("KaChat secret: recovery phrase"))
    }

    @Test
    fun `a copied gift link is wiped after half an hour (audit 2026-12-07 L22)`() {
        org.junit.Assert.assertEquals(1_800_000L, SENSITIVE_LINK_WIPE_DELAY_MS)
        assertTrue(shouldWipeClip("KaChat secret: Kaspa Gift link"))
    }

    @Test
    fun `something the user copied since is left alone`() {
        assertFalse(shouldWipeClip("address"))
        assertFalse(shouldWipeClip(""))
    }
}
