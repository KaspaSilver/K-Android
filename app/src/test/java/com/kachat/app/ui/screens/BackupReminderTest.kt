package com.kachat.app.ui.screens

import com.kachat.app.ui.screens.BackupReminder.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When K asks for the backup (iOS f4e704f4 `BackupReminderPresenter`, and 03fbc59c's fix). */
class BackupReminderTest {
    @Test
    fun `the backup comes before the check, and nothing owed asks nothing`() {
        assertEquals(Ask.BACKUP, BackupReminder.owed(isPending = true, isHygieneDue = false))
        assertEquals(Ask.BACKUP, BackupReminder.owed(isPending = true, isHygieneDue = true))
        assertEquals(Ask.CHECK, BackupReminder.owed(isPending = false, isHygieneDue = true))
        assertNull(BackupReminder.owed(isPending = false, isHygieneDue = false))
    }

    @Test
    fun `asked once for each opening, and not over its own steps`() {
        assertTrue(BackupReminder.mayStart(Ask.BACKUP, isUp = false, stepsOpen = false, answered = false))
        assertFalse(BackupReminder.mayStart(null, isUp = false, stepsOpen = false, answered = false))
        assertFalse(BackupReminder.mayStart(Ask.BACKUP, isUp = true, stepsOpen = false, answered = false))
        assertFalse(BackupReminder.mayStart(Ask.CHECK, isUp = false, stepsOpen = true, answered = false))
        assertFalse(BackupReminder.mayStart(Ask.BACKUP, isUp = false, stepsOpen = false, answered = true))
    }

    @Test
    fun `K opened again is a return from the background, not from a screen K opened itself`() {
        assertTrue(BackupReminder.isReopened(wentToBackground = true, backFromOwnScreen = false))
        assertFalse(BackupReminder.isReopened(wentToBackground = true, backFromOwnScreen = true))
        assertFalse(BackupReminder.isReopened(wentToBackground = false, backFromOwnScreen = false))
    }

    @Test
    fun `the steps are open until another page is in front`() {
        assertTrue(BackupReminder.stepsStillOpen(true, "account_backup"))
        assertTrue(BackupReminder.stepsStillOpen(true, "backup_hygiene"))
        assertTrue(BackupReminder.stepsStillOpen(true, null))
        assertFalse(BackupReminder.stepsStillOpen(true, "chats"))
        assertFalse(BackupReminder.stepsStillOpen(false, "account_backup"))
    }
}
