package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Add members" asked in the app's panel (iOS 4b37172c `addConfirmNote`): the question, then the fee. */
class AddMembersPanelNoteTest {
    @Test
    fun feeLineGoesAParagraphUnderTheQuestion() {
        assertEquals(
            "Add 2 members to the group?\n\nEstimated fee: 0.0004 KAS",
            addMembersPanelNote("Add 2 members to the group?", "Estimated fee: 0.0004 KAS"),
        )
    }

    @Test
    fun feeLineIsTrimmed() {
        assertEquals(
            "Add 1 member to the group?\n\nEstimated fee: 0.0002 KAS",
            addMembersPanelNote("Add 1 member to the group?", "  Estimated fee: 0.0002 KAS\n"),
        )
    }

    @Test
    fun noFeeLineLeavesTheQuestionAlone() {
        assertEquals("Add 1 member to the group?", addMembersPanelNote("Add 1 member to the group?", ""))
        assertEquals("Add 1 member to the group?", addMembersPanelNote("Add 1 member to the group?", "   "))
    }
}
