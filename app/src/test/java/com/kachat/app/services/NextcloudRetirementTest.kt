package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Test

/** iOS fda98c49 `NextcloudRetirement`: every login an older build saved is found, to be revoked and forgotten. */
class NextcloudRetirementTest {
    @Test
    fun `each account's saved login is found once, and the pre-account one too`() {
        val keys = setOf(
            "server_aa11", "username_aa11", "app_password_aa11", "auto_backup_enabled_aa11",
            "app_password_bb22",
            "server", "app_password",
            "start_folder_cc33",
        )
        assertEquals(setOf<String?>("aa11", "bb22", null), NextcloudRetirement.storedLoginSuffixes(keys).toSet())
    }

    @Test
    fun `a file with no login has nothing to revoke`() {
        assertEquals(emptyList<String?>(), NextcloudRetirement.storedLoginSuffixes(setOf("start_folder_aa11", "talk_calls_available")))
    }
}
