package com.kachat.app.services

import com.kachat.app.util.UserFacingError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Conditional backup uploads (iOS 46bde0ad, audit 2026-12-01-3 R7) and Nextcloud's error
 *  sentences reaching the reader (audit 2026-12-01-2 M9). No app resources here: the English. */
class NextcloudConditionalUploadTest {

    @Test
    fun `the PUT names the version it read`() {
        assertEquals("If-Match" to "\"abc123\"", NextcloudService.uploadConditionHeader(NextcloudService.UploadCondition.IfMatch("abc123")))
        assertEquals("If-None-Match" to "*", NextcloudService.uploadConditionHeader(NextcloudService.UploadCondition.IfNoneMatch))
        assertNull(NextcloudService.uploadConditionHeader(NextcloudService.UploadCondition.None))
    }

    @Test
    fun `nextcloud sentences are shown, not read as a network error`() {
        assertEquals("Nextcloud returned HTTP 412.", UserFacingError.message(IOException("Nextcloud returned HTTP 412."), "Backup failed"))
        assertEquals(
            NextcloudService.BAD_CREDENTIALS_MESSAGE,
            UserFacingError.message(IOException(NextcloudService.BAD_CREDENTIALS_MESSAGE), "Could not connect"),
        )
        assertEquals(
            "Unexpected response from the Nextcloud server.",
            UserFacingError.message(IOException("Unexpected response from the Nextcloud server."), "Backup failed"),
        )
        val stopped = "The backup download stopped early (10 of 20 bytes). Nothing on the server was changed, so trying again is safe."
        assertEquals(stopped, UserFacingError.message(IOException(stopped), "Backup failed"))
    }

    @Test
    fun `an upload cut off keeps its numbers in order`() {
        val e = NextcloudUploadCutOffException(sentBytes = 2_000, storedBytes = 1_500)
        assertEquals(
            "The backup upload was cut off: the server stored 1500 of 2000 bytes. Something between this device and Nextcloud is ending large uploads early.",
            UserFacingError.message(e, "Backup failed"),
        )
    }
}
