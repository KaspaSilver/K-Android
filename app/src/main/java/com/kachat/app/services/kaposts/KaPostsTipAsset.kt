package com.kachat.app.repository

/**
 * KaPost Settings > Tip In: what a tap on Tip sends (iOS `KaPostsTipAsset`, 148a5331). Kaspa only
 * since Trestly closed (iOS cf8b57dd): a saved "kusdt" or Ask Each Time reads as Kaspa, and the
 * Tip In choice is gone. Kept so the stored setting still reads.
 */
enum class KaPostsTipAsset(val raw: String?) {
    KASPA("kaspa");

    companion object {
        /** A stored value: always [KASPA] now (iOS cf8b57dd: "kusdt" no longer decodes). */
        @Suppress("UNUSED_PARAMETER")
        fun fromRaw(raw: String?): KaPostsTipAsset = KASPA

        /** What a tap on Tip sends: always Kaspa since kUSDT left (iOS cf8b57dd `kaPostsTipAssetInUse`). */
        @Suppress("UNUSED_PARAMETER")
        fun inUse(tipAsset: KaPostsTipAsset, defaultTipSompi: Long?, defaultTipFiat: Pair<Double, String>?): KaPostsTipAsset = KASPA
    }
}
