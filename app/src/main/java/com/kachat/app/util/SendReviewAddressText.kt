package com.kachat.app.util

/**
 * An address as a send's Review shows it (iOS 46bde0ad `SendReviewAddress.wrappable`, owner
 * 2026-12-01): in full, with a zero-width space after every character, so it wraps at the edge
 * wherever it must instead of being cut or hyphenated. Display only: never copy or send this
 * string.
 */
object SendReviewAddressText {
    const val ZERO_WIDTH_SPACE = '​'

    fun wrappable(address: String): String = address.toList().joinToString(ZERO_WIDTH_SPACE.toString())
}
