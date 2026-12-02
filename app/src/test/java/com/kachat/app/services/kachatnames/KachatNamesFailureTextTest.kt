package com.kachat.app.services.kachatnames

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What people see for a [KachatNames.Failure] is one of a few sentences, never its detail
 *  (iOS 46bde0ad, audit 2026-12-01-2 L28). */
class KachatNamesFailureTextTest {
    @Test
    fun aFailureShowsASentenceNotItsDetail() {
        assertEquals(KachatNames.Failure.SHOWN_STILL_LOADING, KachatNames.Failure("the registry is still being read from the chain").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_CANT_CHECK, KachatNames.Failure("the names indexer answered 502").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_STILL_LOADING, KachatNames.Failure("no gaps around alice yet - refresh").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_STILL_LOADING, KachatNames.Failure.WAITS_FOR_EARLIER_TRANSACTION.shownKey)
        assertEquals(KachatNames.Failure.SHOWN_NOT_ENOUGH_KAS, KachatNames.Failure("register: insufficient funds: need 5").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_NAME_LENGTH, KachatNames.Failure("a name is 1..32 characters").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_NAME_CHARACTERS, KachatNames.Failure("a name is a-z, 0-9 and '-' only").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_NAME_HYPHEN, KachatNames.Failure("a name cannot start or end with '-'").shownKey)
        assertEquals(KachatNames.Failure.SHOWN_UPGRADING, KachatNames.Failure.OUTDATED_REGISTRY.shownKey)
        assertEquals(KachatNames.Failure.SHOWN_UPDATE_K, KachatNames.Failure.NEWER_REGISTRY.shownKey)
        assertEquals(KachatNames.Failure.SHOWN_SOMETHING_WRONG, KachatNames.Failure("commit: no record").shownKey)
    }

    @Test
    fun aSentenceForPeopleIsShownAsItIs() {
        val f = KachatNames.Failure.forPeople("Le registre ne peut pas être vérifié.")
        assertEquals("Le registre ne peut pas être vérifié.", f.peopleSentence)
        assertEquals("Le registre ne peut pas être vérifié.", f.message)
        assertNull(KachatNames.Failure("a detail").peopleSentence)
    }
}
