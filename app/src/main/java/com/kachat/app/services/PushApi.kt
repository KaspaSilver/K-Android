package com.kachat.app.services

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.HTTP
import retrofit2.http.POST

/**
 * Retrofit client for the KaChat indexer's push-registration API (the same host that serves
 * the chats - `AppSettingsRepository.pushIndexerUrl`, default https://indexer.kachat.app).
 *
 * Wire-compatible with the iOS client and the Rust server (`kasia-indexer` `/v1/push/...`). The
 * registration is authenticated by a BIP-340 Schnorr signature over a canonical preimage; see
 * [PushRegistrationManager] for how the signed body is built.
 */
interface PushApi {
    /** Obtain a single-use nonce + validity window for a signed mutation. */
    @POST("v1/push/challenge")
    suspend fun challenge(): PushChallengeResponse

    @POST("v1/push/register")
    suspend fun register(@Body body: PushRegistrationRequest): PushResponse

    // DELETE with a body — Retrofit needs the explicit @HTTP form for that.
    @HTTP(method = "DELETE", path = "v1/push/unregister", hasBody = true)
    suspend fun unregister(@Body body: PushUnregisterRequest): PushResponse
}

data class PushChallengeResponse(
    @SerializedName("nonce") val nonce: String,
    @SerializedName("issued_at_ms") val issuedAtMs: Long,
    @SerializedName("expires_at_ms") val expiresAtMs: Long,
)

data class PushResponse(
    @SerializedName("status") val status: String? = null,
)

/**
 * `watched_group_ids`: when non-null, the server selects the `TransitionalGroups` auth-preimage
 * format (adds the group-hash line and forces the `group_v1` capability, requiring
 * primary_address == wallet_address) — [PushRegistrationManager.buildAuthPreimage] signs the
 * matching shape. When null it's omitted, so the server falls back to `LegacyV1` (DM only). Each entry is a lowercase 64-hex blinded group id (per group, per watched member).
 */
data class PushRegistrationRequest(
    @SerializedName("device_token") val deviceToken: String,
    @SerializedName("platform") val platform: String,
    @SerializedName("watched_addresses") val watchedAddresses: List<String>,
    @SerializedName("watched_group_ids") val watchedGroupIds: List<String>? = null,
    @SerializedName("capabilities") val capabilities: List<String> = emptyList(),
    @SerializedName("primary_address") val primaryAddress: String? = null,
    @SerializedName("aliases") val aliases: List<String> = emptyList(),
    /** The Public Chats and KaPosts fields (back since iOS 148a5331): the rooms whose bell is on,
     *  and this account's KaPost key, switches and watched authors. */
    @SerializedName("watched_broadcast_channels") val watchedBroadcastChannels: List<String> = emptyList(),
    @SerializedName("hidden_broadcast_senders") val hiddenBroadcastSenders: Map<String, List<String>> = emptyMap(),
    @SerializedName("kaposts_pubkey") val kaPostsPubkey: String? = null,
    @SerializedName("kaposts_notify_likes") val kaPostsNotifyLikes: Boolean = false,
    @SerializedName("kaposts_notify_dislikes") val kaPostsNotifyDislikes: Boolean = false,
    @SerializedName("kaposts_notify_comments") val kaPostsNotifyComments: Boolean = false,
    @SerializedName("kaposts_notify_reposts") val kaPostsNotifyReposts: Boolean = false,
    @SerializedName("kaposts_notify_follows") val kaPostsNotifyFollows: Boolean = false,
    /** "mentioned you" (Settings > KaPost > Mentions; iOS 8cb4c88e, audit 2026-11-24 notifications). */
    @SerializedName("kaposts_notify_mentions") val kaPostsNotifyMentions: Boolean = true,
    /**
     * Settings > Notifications > Play sound: false makes every push from the service silent
     * (kasia-indexer `notify_sound`, `silent_tokens`), Received KAS and .kachat included (iOS
     * 8cb4c88e, audit 2026-11-24 notifications).
     */
    @SerializedName("notify_sound") val notifySound: Boolean = true,
    @SerializedName("kaposts_watch_authors") val kaPostsWatchAuthors: List<String> = emptyList(),
    /**
     * Everyone this account blocked or muted on KaPost (66-hex): the push service sends no KaPost
     * push whose actor is one of them (kasia-indexer `kaposts_blocked_pubkeys`; the list replaces
     * the stored one). iOS 428a797b, audit 2026-11-21 #16.
     */
    @SerializedName("kaposts_blocked_pubkeys") val kaPostsBlockedPubkeys: List<String> = emptyList(),
    /**
     * "k": this registration is K, the all-in-one app, which takes every kind of push (chats,
     * groups, KaPost, rooms, Received KAS, .kachat). Without it the push service treats the
     * registration as the old chats-only KaChat (kachat-indexer docs/K_ALL_IN_ONE_PUSH.md).
     */
    @SerializedName("app") val app: String? = null,
    /**
     * Received KAS (`address_activity`): the spending and Cold Storage addresses whose receives
     * notify; empty with Address Activity off. The chatting address stays in [watchedAddresses].
     */
    @SerializedName("watch_only_addresses") val watchOnlyAddresses: List<String> = emptyList(),
    /**
     * The gift and invite links this account gave that wait to be opened (owner, 2026-12-05: the indexer's only part in
     * gifts and invites): a `gift_opened` push when one is spent (iOS d866f750, kachat-indexer docs/GIFT_OPENED_PUSH.md).
     */
    @SerializedName("gift_addresses") val giftAddresses: List<String> = emptyList(),
    /**
     * This account's gift request pot, once it has held Kaspa (owner, 2026-12-05): a `gift_request` push for each request
     * (iOS b4ca4a7b, kachat-indexer docs/GIFT_REQUEST_PUSH.md).
     */
    @SerializedName("gift_request_pots") val giftRequestPots: List<String> = emptyList(),
    /**
     * This account's vault addresses a withdrawal would be spent from (owner, 2026-12-14): a `vault_spent` push the moment
     * one is spent, so a withdrawal nobody started here is seen while it can still be cancelled (iOS 8004db51,
     * kachat-indexer docs/VAULT_SPENT_PUSH.md). K also checks every time it opens.
     */
    @SerializedName("vault_addresses") val vaultAddresses: List<String> = emptyList(),
    /**
     * People this account blocked: the service sends no message, payment or group invite of theirs (iOS e0b9b90f,
     * kachat-indexer docs/SILENT_SENDERS.md). Each of the two replaces the stored one.
     */
    @SerializedName("blocked_senders") val blockedSenders: List<String> = emptyList(),
    /** People whose messages ring nothing here; their payments and group invites still come. */
    @SerializedName("silent_senders") val silentSenders: List<String> = emptyList(),
    @SerializedName("auth") val auth: PushAuthRequest? = null,
)

data class PushUnregisterRequest(
    @SerializedName("device_token") val deviceToken: String,
    @SerializedName("auth") val auth: PushAuthRequest? = null,
)

data class PushAuthRequest(
    @SerializedName("auth_version") val authVersion: Int = 1,
    @SerializedName("wallet_pubkey") val walletPubkey: String,
    @SerializedName("wallet_address") val walletAddress: String,
    @SerializedName("nonce") val nonce: String,
    @SerializedName("timestamp_ms") val timestampMs: Long,
    @SerializedName("expires_at_ms") val expiresAtMs: Long,
    @SerializedName("signature") val signature: String,
)
