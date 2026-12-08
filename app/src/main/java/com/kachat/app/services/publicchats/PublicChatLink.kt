package com.kachat.app.services.publicchats

import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.util.MessageProtocol

/**
 * Public Chats room links (iOS 148a5331 `KaChatInternalLink.publicChatRoom`): `kachat://broadcast/<room>`,
 * `kaposts://broadcast/<room>` (KaPost's own scheme, registered here since KaPost retired) and
 * `https://share.kdigitalfreedom.app/broadcast/<room>`, or the same on kachat.app
 * ([KaChatLink.LINK_HOSTS], iOS bbb15042). Kept here rather than in the shared link code so Public
 * Chats adds nothing there; the shared link detection calls [parse] to recognise a room link.
 */
object PublicChatLink {
    /** The form that goes out in a share: it previews everywhere and opens the app when installed. */
    fun webUrl(channel: String): String = "https://${KaChatLink.WEB_HOST}/broadcast/$channel"

    /**
     * What sharing a room copies (iOS `publicChatRoomShareText`): the https link alone, whose
     * preview already says "Join #room on K" (iOS cbf88b2d, owner 2026-12-06; a line saying so came
     * first before), never a bare kachat:// line. Through the same gate an incoming link goes
     * through, so a share never emits a link this app would refuse (a stray "#" is stripped).
     */
    fun shareText(channel: String): String {
        val normalized = normalizeAndValidateChannel(channel) ?: MessageProtocol.normalizeChannelName(channel)
        return webUrl(normalized)
    }

    /**
     * The single gate every pasted, scanned or linked room name passes before it is joined or
     * opened (iOS `normalizeAndValidateChannel`). Beyond the protocol's own rules (non-empty, at
     * most 36 characters, no whitespace, no colon) it rejects URL-structural characters, "..",
     * and control, bidi and zero-width characters - the way to make an invite render as a
     * different room than the one it joins. A leading "#" is tolerated and stripped. A retired
     * default room's name comes back as its replacement.
     */
    fun normalizeAndValidateChannel(raw: String): String? {
        var trimmed = raw.trim()
        while (trimmed.startsWith("#")) trimmed = trimmed.removePrefix("#")
        val name = MessageProtocol.normalizeChannelName(trimmed)
        if (!MessageProtocol.isValidChannelName(name)) return null
        if (".." in name) return null
        if (name.any { it in "/\\?#%@\"'<>" || it.isISOControl() }) return null
        if (name.any {
                Character.getType(it) == Character.FORMAT.toInt() ||
                    it.code in 0x200B..0x200F || it.code in 0x202A..0x202E || it.code in 0x2066..0x2069 || it.code == 0xFEFF
            }
        ) return null
        // the machinery rooms (chess, the bots, the arcade) are never a chat anyone joins, from a link or by name (iOS
        // 7d3fc478, audit 2026-12-07-2 L24)
        if (isReservedRoom(name)) return null
        // A retired room's name comes back as the room that replaced it ("kachat-bugs" is
        // "report-bugs"), so an old link, a push or a typed name opens the live room on every path
        // (iOS 961fc05a, audit 2026-11-25 C2). The move off the old room and leaving it use
        // MessageProtocol.normalizeChannelName, which keeps the old name.
        return com.kachat.app.models.FeaturedBroadcastChannels.replacingRetired(name)
    }

    /** A room K keeps for itself (iOS 7d3fc478 `PublicChatService.isReservedRoom`): the service rooms and the hidden
     *  indexer rooms (chess, the bots, the arcade). [name] already normalized. */
    fun isReservedRoom(name: String): Boolean =
        name in com.kachat.app.models.FeaturedBroadcastChannels.SERVICE_CHANNELS ||
            name in com.kachat.app.models.FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS

    /** The room a link names, or null when [raw] isn't a room link or its name fails the gate. */
    fun parse(raw: String): String? {
        val text = raw.trim()
        val start = START.matchAt(text, 0) ?: return null
        val tail = text.substring(start.value.length)
        // One path segment, nothing after it but an optional trailing slash.
        val segment = tail.substringBefore('?').substringBefore('#').trimEnd('/')
        if (segment.isEmpty() || '/' in segment) return null
        val decoded = runCatching { java.net.URLDecoder.decode(segment, "UTF-8") }.getOrNull() ?: return null
        return normalizeAndValidateChannel(decoded)
    }

    /** The first room link in [text], as (the link as written, the room), or null. */
    fun findFirst(text: String): Pair<String, String>? {
        val match = LINK.find(text) ?: return null
        val room = parse(match.value) ?: return null
        return match.value to room
    }

    private const val START_PATTERN =
        """(?:kachat://broadcast/|kaposts://broadcast/|https?://${KaChatLink.LINK_HOST_PATTERN}/broadcast/)"""
    private val START = Regex(START_PATTERN, RegexOption.IGNORE_CASE)
    private val LINK = Regex(START_PATTERN + """[^\s<>"']+""", RegexOption.IGNORE_CASE)
}
