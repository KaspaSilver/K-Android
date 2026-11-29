package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Security audit 2026-11-27 S2: a site never gets K to sign KaPost's block list or a K profile
 * (the indexer's `"<block|unblock>:<pubkey>"` and `"<b64 nick>:<b64 image or empty>:<b64 bio>"`),
 * while Kasshi's sign-in and ordinary messages still sign. S1: the in-app browser's profiles.
 * Release audit 2026-11-29 S2: any three one-word fields count as a profile, not only strict base64.
 */
class SecurityFixSiteSigningTest {

    private val pubkey = "02" + "ab".repeat(32)

    @Test
    fun `block and unblock are refused in any case and after spaces`() {
        for (text in listOf("block:$pubkey", "unblock:$pubkey", "BLOCK:$pubkey", "  Unblock:$pubkey\n")) {
            assertTrue(text, KaChatSiteWallet.looksLikeKaPostAction(text))
        }
    }

    @Test
    fun `the profile broadcast shape is refused`() {
        for (text in listOf(
            "SGFja2Vk::SGk=", // the audit's example: nickname, no image, bio
            "SGFja2Vk:aW1hZ2U=:SGk=",
            "::", // an empty profile verifies too
            "SGk=::",
            " SGFja2Vk::SGk= ",
        )) {
            assertTrue(text, KaChatSiteWallet.looksLikeKaPostAction(text))
        }
    }

    @Test
    fun `a profile the indexer would accept is refused - three fields, each empty or padded base64`() {
        // audit 2026-11-29 S2, checked against the indexer's validate_k_profile (base64 STANDARD,
        // padding required) and iPhone's looksLikeKaPostAction
        for (text in listOf("SGFja2VkIQ==::", "SGk=:aW1hZ2U=:SGk=", "::", "SGk=::SGk=", "a2FzcGE=::")) {
            assertTrue(text, KaChatSiteWallet.looksLikeProfileBroadcast(text))
            assertTrue(text, KaChatSiteWallet.looksLikeKaPostAction(text))
        }
    }

    @Test
    fun `three fields the indexer would reject as a profile still sign, as on iPhone`() {
        // not padded standard base64, so validate_k_profile refuses them: nothing to protect
        for (text in listOf("SGFja2VkIQ::", "SGk-_w==::", "Hacked!::", "a:b:c", "10:30:00", "Time: 10:30")) {
            assertFalse(text, KaChatSiteWallet.looksLikeProfileBroadcast(text))
        }
        assertFalse(KaChatSiteWallet.looksLikeProfileBroadcast("Order 1: two: three"))
        assertFalse(KaChatSiteWallet.looksLikeProfileBroadcast("Meet at 10:30:00"))
        assertFalse(KaChatSiteWallet.looksLikeProfileBroadcast("SGk=::SGk=:SGk="))
        assertFalse(KaChatSiteWallet.looksLikeProfileBroadcast("SGk=:SGk="))
        assertFalse(KaChatSiteWallet.looksLikeProfileBroadcast("Hello from Kasshi"))
    }

    @Test
    fun `Kasshi's sign-in challenge and ordinary messages are still allowed`() {
        val address = "kaspa:qabc"
        val now = 1_800_000_000_000L
        val challenge = "Sign this message to authenticate with KasShi.\n\nAddress: $address\nTimestamp: $now\nNonce: 9f2c4a7e1b3d5f60"
        assertFalse(KaChatSiteWallet.looksLikeKaPostAction(challenge))
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge, address, now))
        for (text in listOf(
            "Hello from Kasshi", "hello:world", "Order 42: two items", "blocked: nothing",
            "Meet at 10:30:00", "Unblocking a friend", "Meeting at 10:30", "Note: see: the docs",
        )) {
            assertFalse(text, KaChatSiteWallet.looksLikeKaPostAction(text))
        }
    }

    @Test
    fun `Kasshi's sign-in challenge is allowed for any address and nonce`() {
        val now = 1_800_000_000_000L
        for (address in listOf("kaspa:qabc", "kaspa:" + "q".repeat(61), "kaspatest:qxyz")) {
            for (nonce in listOf("9f2c4a7e", "ab".repeat(32))) {
                val challenge = "Sign this message to authenticate with KasShi.\n\nAddress: $address\nTimestamp: $now\nNonce: $nonce"
                assertFalse(challenge, KaChatSiteWallet.looksLikeKaPostAction(challenge))
                assertFalse(challenge, KaChatSiteWallet.looksLikeKaPostAction(challenge.replace("\n", "\r\n")))
                assertTrue(challenge, KaChatSiteWallet.isKasshiSignInChallenge(challenge, address, now))
            }
        }
    }

    @Test
    fun `the browser's profiles are its own and only its leftovers are swept`() {
        val name = InAppBrowserData.profileName(1234, 0)
        assertTrue(name.startsWith(InAppBrowserData.PROFILE_PREFIX))
        assertFalse(name == InAppBrowserData.profileName(1234, 1))
        val all = listOf("Default", "kachat-trestly", name, InAppBrowserData.profileName(99, 3))
        assertEquals(listOf(InAppBrowserData.profileName(99, 3)), InAppBrowserData.staleProfiles(all, listOf(name)))
        assertEquals(listOf(name, InAppBrowserData.profileName(99, 3)), InAppBrowserData.staleProfiles(all, emptyList()))
    }
}
