package com.kachat.app.util

import kotlin.math.abs
import kotlin.math.ceil

/**
 * A message's speed (owner, 2026-12-08: Normal, Fast, Priority, Edit): every transaction pays its
 * own fee times the scale. Capped at Priority's 5x: a transaction's fee is at most 0.1 KAS at the
 * network's rate (its mass limit), so 5x stays under [MessageFeeLimit.MAX_SOMPI] and what's shown
 * is what's paid (iOS 7d3fc478 `FeeSpeed`, audit 2026-12-08 M4).
 *
 * iOS multiplies a transaction's absolute fee; Android prices every message by a fee rate (sompi
 * per mass gram, the network's being [KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM]), so a speed is
 * the network's rate times the scale ([rate]): the send prices it from the transaction it builds
 * (its real payload, every input, a compacted rebuild), as iOS's `feeScale` is (audit 2026-12-08
 * M6, -4 L15, -5 L8).
 */
object FeeSpeed {
    const val MAX_SCALE: Double = 5.0

    /** Within a thousandth: the same speed (iOS compares scales so). */
    fun same(a: Double, b: Double): Boolean = abs(a - b) < 0.001

    /** Faster than Normal. */
    fun isFaster(scale: Double): Boolean = scale > 1.0001

    fun clamp(scale: Double): Double = if (scale.isNaN()) 1.0 else scale.coerceIn(1.0, MAX_SCALE)

    /** Worth asking "Use a High Fee?": a faster speed whose whole fee passes 1 KAS (a voice note's,
     *  a photo's). */
    fun needsConfirm(baseSompi: Long, scale: Double): Boolean =
        isFaster(scale) && baseSompi.toDouble() * scale > MessageFeeLimit.MAX_SOMPI.toDouble()

    /** A text's speed asks first past 0.01 KAS, as a typed fee does (audit 2026-12-08 M4). */
    fun textNeedsConfirm(baseSompi: Long, scale: Double): Boolean =
        isFaster(scale) && scaled(baseSompi, scale) > MessageFeeLimit.WARN_SOMPI

    /** What a speed's question asks above: 1 KAS for a voice note or a photo, 0.01 KAS for a text. */
    fun asksAbove(baseSompi: Long, scale: Double, isMedia: Boolean): Boolean =
        if (isMedia) needsConfirm(baseSompi, scale) else textNeedsConfirm(baseSompi, scale)

    fun scaled(baseSompi: Long, scale: Double): Long = ceil(baseSompi.toDouble() * clamp(scale)).toLong()

    /** The fee rate a speed pays; null at Normal (the network's own). */
    fun rate(scale: Double): Long? =
        if (isFaster(scale)) ceil(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM.toDouble() * clamp(scale)).toLong() else null

    /** The speed a whole typed fee for something of [baseSompi] is: never under the network's, never
     *  past Priority (iOS `applyMediaScale(typed / base)`, M4). Null with no base. */
    fun scaleFor(typedSompi: Long, baseSompi: Long?): Double? =
        if (baseSompi == null || baseSompi <= 0L) null else clamp(typedSompi.toDouble() / baseSompi.toDouble())

    /** The Normal / Fast / Priority multiplier [scale] is, null for none (a typed fee, Edit spread
     *  over a note's parts: no speed is lit, audit 2026-12-08-3 L6). */
    fun multiplierOf(scale: Double, multipliers: List<Long> = listOf(1L, 2L, 5L)): Long? =
        multipliers.firstOrNull { same(it.toDouble(), scale) }

    /**
     * Send with a text speed whose fee grew past 0.01 KAS with the text: asked before anything is
     * cleared, so the text stays (audit 2026-12-08-2 M3, -3 M2); one already said yes to isn't asked
     * again, compared by speed so an estimate landing meanwhile doesn't ask again (-3 M1, -4 L30).
     * [feeSompi] is the text's fee at that speed.
     */
    fun sendAsks(feeSompi: Long?, scale: Double, acceptedScale: Double?): Boolean =
        isFaster(scale) && feeSompi != null && feeSompi > MessageFeeLimit.WARN_SOMPI &&
            scale > (acceptedScale ?: 0.0) + 0.0001

    /** A message's own fee (at the network's rate) from the fee shown at [rate]: the fee divided
     *  back by the rate that priced it, times the network's (the composer's implied mass). */
    fun baseFromFee(feeSompi: Long, rate: Double, networkRate: Double): Long =
        if (rate <= 0.0 || networkRate <= 0.0) feeSompi else ceil(feeSompi.toDouble() * networkRate / rate).toLong()
}
