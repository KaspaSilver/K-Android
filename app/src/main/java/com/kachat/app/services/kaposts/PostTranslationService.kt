package com.kachat.app.services

import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Translation for KaPosts, X-style: a post written in another language offers a "Translate post"
 * link, tapping it swaps the text in place, and the link becomes "Translated from Spanish - Show
 * original".
 *
 * The translation itself happens on the KaChat server (see the iOS repo's `TRANSLATION_SERVICE.md`), the way X
 * does it, rather than on the device. On-device translation - ML Kit here, Apple's Translation
 * framework on iOS - was private but cost the reader a language-pack download of tens of megabytes
 * before the first translation finished, and re-translated the same post on every device that read
 * it. A KaPost is immutable, so the server translates it once and serves that answer to everyone
 * forever. Mirrors iOS's `PostTranslationService`.
 *
 * The trade, stated plainly because the on-device design was chosen deliberately to avoid it: post
 * CONTENT is public (it is on the blockDAG), but WHICH posts a reader stopped to translate now
 * reaches the server. The request carries no identity of any kind - no pubkey, no token, no account
 * id - and the server is specified not to log bodies and to warm its cache ahead of demand, so most
 * requests are answered without a translation engine ever seeing them.
 *
 * Language IDENTIFICATION stays on the device (ML Kit's language-id, which is bundled and needs no
 * download). Deciding whether to offer the link at all is asked for every post that scrolls past,
 * and asking a server that would be a request per post.
 */
@Singleton
class PostTranslationService @Inject constructor(
    private val settings: com.kachat.app.repository.AppSettingsRepository,
) {

    sealed interface TranslationState {
        data object Translating : TranslationState
        /** [sourceName] is the localized language name for the "Translated from X" line. */
        data class Translated(val text: String, val sourceName: String) : TranslationState
        /**
         * Retryable: a dropped connection, a timeout, a server that was briefly down. The link
         * stays live and says so.
         */
        data object Failed : TranslationState
        /**
         * Terminal for this post and this reader: the pair is not served, the post is too long,
         * the text was already in the reader's language. Retrying cannot change the answer, so the
         * affordance says what happened instead of inviting a pointless second tap.
         */
        data class Unavailable(val reason: String) : TranslationState
    }

    /** Raised for anything the server told us. [terminal] marks the answers a retry cannot change. */
    class TranslationException(
        message: String,
        val code: String? = null,
        val terminal: Boolean = false,
    ) : Exception(message) {
        /** What the reader is told under the post. */
        val readerMessage: String
            get() = if (code == "UNSUPPORTED_PAIR") "Not available in your language"
            else message ?: "Translation unavailable"
    }

    private val languageIdentifier by lazy { LanguageIdentification.getClient() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /**
     * The locale the reader actually reads KaChat in: Settings > Language when it has been set,
     * and the device's own locale only for "System".
     *
     * Deliberately not `Locale.getDefault()` alone. The in-app override is applied through
     * `AppCompatDelegate.setApplicationLocales`, which reliably re-resolves resources but is not
     * guaranteed to move the process-wide JVM default that a `@Singleton` with no Activity context
     * would read here. Getting this wrong is what left a reader who picked Vietnamese on an
     * English phone with no Translate link on English posts at all (source == target, so nothing
     * was offered) and Vietnamese posts translated INTO English.
     */
    private fun readerLocale(): Locale =
        AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()

    /** The reader's language, as the bare subtag the server expects ("en", not "en-GB"). Public
     *  because callers cache per-post "worth offering?" answers and have to throw them away when
     *  the reader changes language. */
    fun targetLanguage(): String? = serverLanguage(readerLocale().language)

    /**
     * The post's language, or null when it cannot be identified confidently.
     *
     * URLs and @mentions are stripped first: a post that is mostly a link otherwise identifies as
     * whatever language the URL's letters resemble. Below [MIN_LETTERS] letters, identification is
     * guesswork - emoji-only and "gm" posts fall out here - and a wrong guess is worse than no
     * offer, because it puts a "Translate from Portuguese" link under readable English.
     */
    suspend fun detectLanguage(text: String): String? = withContext(Dispatchers.Default) {
        detectLanguageOffMain(text)
    }

    // Off the main thread, also for the cheap part (the stripping and the script count): a public
    // room flung into its history asks this for every row coming into view (iOS b2d6775c).
    private suspend fun detectLanguageOffMain(text: String): String? {
        val stripped = strippedForDetection(text)
        val letterCount = stripped.count { it.isLetter() }
        // Below this the recognizer is not worth running: emoji-only and "gm" posts fall out.
        // Deliberately NOT the old twelve-letter floor, which rejected "đang rất hóng" (eleven
        // letters, Vietnamese at 1.00) before the recognizer ever ran (iOS). Text in another
        // script needs only 2: "大家好" is three characters and showed no Translate (iOS b2d6775c).
        val script = dominantScript(stripped)
        if (letterCount < lettersNeededToDetect(script)) return null
        // Hangul letters on their own ("ㅋㅋ", "ㅠㅠ") are laughter and crying, not Korean to
        // translate (iOS audit 2026-11-28 L10)
        if (isHangulJamoOnly(stripped)) return null
        val hypotheses = try {
            languageIdentifier.identifyPossibleLanguages(stripped).await()
                .filter { it.languageTag != UNDETERMINED }
                .sortedByDescending { it.confidence }
        } catch (e: Exception) {
            Log.w(TAG, "Language identification failed", e)
            return null
        }
        val best = hypotheses.firstOrNull() ?: return null
        // Script beats probability (iOS). The identifier weights Latin words heavily, so a post
        // in a non-Latin script that also carries brand names, tickers or a "GM" can come back as
        // a Latin-script language outright. When the text is overwhelmingly written in one
        // script, a language that is not written in that script is simply the wrong answer,
        // whatever confidence was attached to it - the best hypothesis that IS written in that
        // script wins instead, with no confidence floor: Cyrillic text is not Swedish, and the
        // script already said so.
        if (script != null && script != LATIN_SCRIPT) {
            // No confidence floor and no length floor on this branch: the floors exist to stop a
            // coin-flip between two Latin-script languages, and neither is needed to know that
            // Cyrillic text is not Swedish - five letters of kana identify as Japanese at 1.00.
            val pick = if (scriptOf(best.languageTag) != script) {
                hypotheses.firstOrNull { scriptOf(it.languageTag) == script } ?: best
            } else best
            // Two or three letters: only a fairly sure answer (iOS audit 2026-11-28 L10), counting
            // the language's variants together ("大家好" can split between zh-Hant and zh-Hans).
            // Longer text keeps no floor.
            if (letterCount < MIN_LETTERS_TO_DETECT &&
                !shortNonLatinSureEnough(pick.languageTag, hypotheses.map { it.languageTag to it.confidence })
            ) return null
            return bareTag(pick.languageTag)
        }
        // Latin script: the floor scales with length. Short text is where the coin-flips live,
        // so it has to be nearly certain ("bom dia" 0.79 passes, "hola" 0.56 does not); from
        // MIN_LETTERS up the usual floor applies.
        val floor = if (letterCount >= MIN_LETTERS) MIN_CONFIDENCE else SHORT_TEXT_CONFIDENCE
        if (best.confidence < floor) return null
        return bareTag(best.languageTag)
    }

    /** ML Kit returns BCP-47 with a region for some languages ("zh-Hans"); the server takes the
     *  bare subtag. */
    private fun bareTag(tag: String): String? = serverLanguage(tag)

    /**
     * The ISO 15924 script a language is normally written in, from ICU's likely-subtags data
     * ("ru" -> "ru_Cyrl_RU"), so there is no hand-maintained language-to-script table to fall out
     * of date.
     */
    private fun scriptOf(languageTag: String): String? = try {
        android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLanguageTag(languageTag))
            .script.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    /**
     * True when this post is worth offering a Translate link for: identifiable, not already in the
     * reader's language, and a pair the configured service can actually serve.
     *
     * [detectedSource] lets a caller that has already identified the language pass it in rather
     * than paying for a second ML Kit round trip on the same text.
     */
    suspend fun canOfferTranslation(text: String, detectedSource: String? = null): Boolean {
        // No translation service on this network (testnet): Translate isn't offered, rather than
        // falling back to the mainnet server (iOS 0bda85e).
        if (settings.translationServiceUrl.first().isBlank()) return false
        val target = targetLanguage() ?: return false
        val source = detectedSource ?: detectLanguage(text) ?: return false
        if (source == target) return false
        // A few Kanji read as Chinese, but a Japanese reader reads them as they are (iOS audit
        // 2026-11-28 L10).
        if (source == "zh" && target == "ja" && isShortHanOnly(text)) return false
        val supported = supportedLanguages() ?: return true
        return source in supported.source && target in supported.target
    }

    /** Localized name of a language tag, for "Translated from X", in the reader's own language. */
    fun displayName(languageTag: String): String =
        Locale.forLanguageTag(languageTag).getDisplayLanguage(readerLocale())
            .ifBlank { languageTag }

    /** The translated text plus the source language the SERVER detected, which beats our guess. */
    data class Result(val text: String, val sourceLanguage: String?)

    /**
     * Translates [text] into the reader's language.
     *
     * [postId] is the txid where there is one. The server caches by it, so a post someone else
     * already translated into this language comes back without a translation engine running at
     * all; a post with no txid (a local session post) is translated but not cached.
     *
     * Throws on any failure; the caller turns that into [TranslationState.Failed], or
     * [TranslationState.Unavailable] for a [TranslationException] marked terminal.
     */
    suspend fun translate(text: String, postId: String?): Result = withContext(Dispatchers.IO) {
        val target = targetLanguage() ?: throw TranslationException("No language for the current locale")
        val base = settings.translationServiceUrl.first().trimEnd('/')

        val post = JSONObject().put("text", text)
        if (!postId.isNullOrEmpty()) post.put("id", postId)
        val body = JSONObject()
            .put("target", target)
            .put("posts", JSONArray().put(post))

        val request = Request.Builder()
            .url("$base/translate")
            // Deliberately no identity header of any kind - see the note on this class.
            .post(body.toString().toRequestBody(JSON))
            .build()

        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val json = runCatching { JSONObject(payload) }.getOrNull()
                val message = json?.optString("error")?.takeIf { it.isNotBlank() }
                val code = json?.optString("code")?.takeIf { it.isNotBlank() }
                throw TranslationException(message ?: "HTTP ${response.code}", code, code in TERMINAL_CODES)
            }
            val entry = JSONObject(payload).optJSONArray("translations")?.optJSONObject(0)
                ?: throw TranslationException("Unexpected response from the translation service")
            entry.optString("error").takeIf { it.isNotBlank() }?.let { message ->
                val code = entry.optString("code").takeIf { it.isNotBlank() }
                throw TranslationException(message, code, code in TERMINAL_CODES)
            }
            // The server returns the text unchanged when it decides the post was already in the
            // reader's language - our detection is a guess and is sometimes wrong. Showing the
            // same text back under a "Translated from" line would look broken, and inviting a
            // retry is worse: the second tap gets the same answer.
            if (entry.optBoolean("untranslated", false)) {
                throw TranslationException("Already in your language", "UNTRANSLATED", terminal = true)
            }
            val translated = entry.optString("text").takeIf { it.isNotBlank() }
                ?: throw TranslationException("Unexpected response from the translation service")
            // A language the server doesn't know (Latin) comes back as it was, under a guessed source: "Translated
            // from Romanian" over the same words looked broken (iOS 712ac6ae).
            if (wordsOnly(translated) == wordsOnly(text)) {
                throw TranslationException("Translation unavailable", "UNCHANGED", terminal = true)
            }
            Result(translated, entry.optString("source").takeIf { it.isNotBlank() })
        }
    }

    // MARK: - Supported languages

    private data class SupportedLanguages(val source: Set<String>, val target: Set<String>)

    /** Base URL to what it answered. The inner value is null for a deployment that does not
     *  implement the endpoint, cached so we ask that question once and not once per post. */
    @Volatile
    private var supportedCache: Pair<String, SupportedLanguages?>? = null
    private val supportedMutex = Mutex()

    /**
     * What the configured service can actually translate (`GET /translate/languages`), so a reader
     * whose language the deployment does not serve is never offered a link that can only fail.
     *
     * Null means "we do not know", either because the endpoint is absent or the request failed.
     * Both fall back to offering the link anyway, which is what the iOS repo's `TRANSLATION_SERVICE.md`
     * specifies.
     */
    private suspend fun supportedLanguages(): SupportedLanguages? {
        val base = settings.translationServiceUrl.first().trimEnd('/')
        supportedCache?.let { if (it.first == base) return it.second }
        return supportedMutex.withLock {
            supportedCache?.let { if (it.first == base) return@withLock it.second }
            val fetched = fetchSupportedLanguages(base)
            supportedCache = base to fetched
            fetched
        }
    }

    /**
     * Reads the supported-language list from the configured service. Called when KaPosts
     * comes on screen. Asked once per launch plus whenever the service URL changes (iOS
     * `refreshSupportedLanguages`: `if supportedLanguages != nil, supportedLanguagesURL == url
     * { return }`, audit 2026-11-29 B1): a list already known for this URL is kept, so opening
     * Profile, the feed or a room again makes no request. A failed or absent answer is asked again.
     */
    suspend fun refreshSupportedLanguages() {
        val base = settings.translationServiceUrl.first().trimEnd('/')
        if (!needsSupportedFetch(supportedCache, base)) return
        supportedMutex.withLock {
            // a refresh that waited on the lock may find the list already read
            if (!needsSupportedFetch(supportedCache, base)) return@withLock
            val fetched = fetchSupportedLanguages(base)
            // Keep a known-good answer when the refresh itself failed: "we do not know" would
            // start offering links a moment ago known to be unservable.
            if (fetched != null || supportedCache?.first != base) supportedCache = base to fetched
        }
    }

    private suspend fun fetchSupportedLanguages(base: String): SupportedLanguages? =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url("$base/translate/languages").get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val json = JSONObject(response.body?.string().orEmpty())
                    val source = json.optJSONArray("source").toLowerSet()
                    val target = json.optJSONArray("target").toLowerSet()
                    if (source.isEmpty() || target.isEmpty()) null
                    else SupportedLanguages(source, target)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Supported-language list unavailable", e)
                null
            }
        }

    private fun JSONArray?.toLowerSet(): Set<String> {
        if (this == null) return emptySet()
        return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() }?.lowercase() }.toSet()
    }

    private fun strippedForDetection(text: String): String =
        text.replace(URL_REGEX, " ").replace(MENTION_REGEX, " ")

    companion object {
        private const val TAG = "KaChatTranslate"

        /** Whether [refreshSupportedLanguages] must ask: no list known yet for [base] (none
         *  cached, another URL cached, or the last answer was "we do not know"). Pure, for tests
         *  (audit 2026-11-29 B1). */
        internal fun <T : Any> needsSupportedFetch(cache: Pair<String, T?>?, base: String): Boolean =
            cache == null || cache.first != base || cache.second == null
        private const val UNDETERMINED = "und"
        /** Where the long-text confidence floor takes over from the short-text one. */
        private const val MIN_LETTERS = 12
        /** Below this the recognizer is not worth running on Latin text: emoji-only and "gm"
         *  posts fall out here. */
        private const val MIN_LETTERS_TO_DETECT = 4
        /** The same floor for text in another script, where a character carries far more:
         *  "大家好" ("hello everyone") is three characters (iOS b2d6775c). */
        private const val MIN_NON_LATIN_LETTERS_TO_DETECT = 2

        /** Letters a text needs before its language is worked out, by its dominant script
         *  ([dominantScript]): 2 in a non-Latin script, else 4 (mixed text counts as Latin). */
        internal fun lettersNeededToDetect(dominantScript: String?): Int =
            if (dominantScript != null && dominantScript != LATIN_SCRIPT) MIN_NON_LATIN_LETTERS_TO_DETECT
            else MIN_LETTERS_TO_DETECT

        /** Whether [text] has enough letters for its language to be worked out at all: the rule
         *  the recognizer applies with [lettersNeededToDetect], whole, for the tests. */
        @VisibleForTesting
        internal fun hasEnoughLettersToDetect(text: String): Boolean {
            val stripped = text.replace(URL_REGEX, " ").replace(MENTION_REGEX, " ")
            return stripped.count { it.isLetter() } >= lettersNeededToDetect(dominantScript(stripped))
        }

        /** How sure a two- or three-letter non-Latin text must be (iOS audit 2026-11-28 L10). */
        private const val SHORT_NON_LATIN_CONFIDENCE = 0.5f

        /** Hangul letters alone, every one a jamo (U+1100-11FF, U+3130-318F): "ㅋㅋ" is laughter,
         *  "ㅠㅠ" crying, nothing to translate (iOS audit 2026-11-28 L10). Pure, for tests. */
        internal fun isHangulJamoOnly(text: String): Boolean {
            val letters = text.codePoints().toArray().filter { Character.isLetter(it) }
            return letters.isNotEmpty() && letters.all { it in 0x1100..0x11FF || it in 0x3130..0x318F }
        }

        /** Whether a two- or three-letter non-Latin text's [pick] is sure enough: its language's
         *  confidences, variants summed ("zh-Hant" + "zh-Hans"), reach 0.5 (iOS audit 2026-11-28
         *  L10). Pure, for tests. */
        internal fun shortNonLatinSureEnough(pick: String, hypotheses: List<Pair<String, Float>>): Boolean {
            val base = pick.substringBefore('-')
            val total = hypotheses.filter { it.first.substringBefore('-') == base }.sumOf { it.second.toDouble() }
            return total >= SHORT_NON_LATIN_CONFIDENCE
        }

        /** Under four letters (URLs and @mentions left out), every one a Han character, no kana
         *  (iOS `isShortHanOnly`, audit 2026-11-28 L10). Pure, for tests. */
        internal fun isShortHanOnly(text: String): Boolean {
            val stripped = text.replace(URL_REGEX, " ").replace(MENTION_REGEX, " ")
            val letters = stripped.codePoints().toArray().filter { Character.isLetter(it) }
            if (letters.isEmpty() || letters.size >= MIN_LETTERS_TO_DETECT) return false
            return letters.all {
                runCatching { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }.getOrDefault(false)
            }
        }

        /** Latin-script floor from [MIN_LETTERS] letters up (iOS 0.55). */
        private const val MIN_CONFIDENCE = 0.55f
        /** Latin-script floor for text shorter than [MIN_LETTERS]: nearly certain, which short
         *  replies in another language commonly are (iOS 0.75). */
        private const val SHORT_TEXT_CONFIDENCE = 0.75f
        private const val LATIN_SCRIPT = "Latn"
        /**
         * Generous, because the FIRST request for a language pair can make the server load that
         * pair's model. Everyone after that is answered from its cache in well under a second, so
         * the only reader who ever waits this long is the one who asked first. A 20s cap here
         * turned that one reader's request into a failure banner.
         */
        private const val TIMEOUT_SECONDS = 45L
        /** Server answers a second tap cannot change. */
        private val TERMINAL_CODES = setOf(
            "UNSUPPORTED_PAIR", "TEXT_TOO_LONG", "INVALID_POST_ID", "MISSING_PARAMETER",
        )
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val URL_REGEX = Regex("""https?://\S+""")
        private val MENTION_REGEX = Regex("""@[A-Za-z0-9._-]+""")

        /**
         * The script most of the letters are written in, when one clearly dominates (at least 70%
         * of the letters), as an ISO 15924 code; null for mixed text or no letters.
         */
        internal fun dominantScript(text: String): String? {
            val counts = HashMap<Character.UnicodeScript, Int>()
            var letters = 0
            for (cp in text.codePoints().toArray()) {
                if (!Character.isLetter(cp)) continue
                val script = try { Character.UnicodeScript.of(cp) } catch (_: Exception) { continue }
                if (script == Character.UnicodeScript.COMMON || script == Character.UnicodeScript.INHERITED) continue
                letters++
                counts[script] = (counts[script] ?: 0) + 1
            }
            if (letters == 0) return null
            val (script, count) = counts.maxByOrNull { it.value } ?: return null
            if (count < letters * 0.7) return null
            return scriptCode(script)
        }

        /** Unicode script enum -> ISO 15924 four-letter code, for the scripts ICU reports. */
        private fun scriptCode(script: Character.UnicodeScript): String? = when (script) {
            Character.UnicodeScript.LATIN -> "Latn"
            Character.UnicodeScript.CYRILLIC -> "Cyrl"
            Character.UnicodeScript.GREEK -> "Grek"
            Character.UnicodeScript.ARABIC -> "Arab"
            Character.UnicodeScript.HEBREW -> "Hebr"
            Character.UnicodeScript.HAN -> "Hani"
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "Jpan"
            Character.UnicodeScript.HANGUL -> "Kore"
            Character.UnicodeScript.THAI -> "Thai"
            Character.UnicodeScript.DEVANAGARI -> "Deva"
            Character.UnicodeScript.BENGALI -> "Beng"
            Character.UnicodeScript.TAMIL -> "Taml"
            Character.UnicodeScript.TELUGU -> "Telu"
            Character.UnicodeScript.GUJARATI -> "Gujr"
            Character.UnicodeScript.GURMUKHI -> "Guru"
            Character.UnicodeScript.KANNADA -> "Knda"
            Character.UnicodeScript.MALAYALAM -> "Mlym"
            Character.UnicodeScript.SINHALA -> "Sinh"
            Character.UnicodeScript.MYANMAR -> "Mymr"
            Character.UnicodeScript.KHMER -> "Khmr"
            Character.UnicodeScript.LAO -> "Laoo"
            Character.UnicodeScript.GEORGIAN -> "Geor"
            Character.UnicodeScript.ARMENIAN -> "Armn"
            Character.UnicodeScript.ETHIOPIC -> "Ethi"
            Character.UnicodeScript.TIBETAN -> "Tibt"
            else -> null
        }
    }
}

/** [tag]'s language as the translation server and iPhone name it: Android before 15 still says "in", "iw" and "ji" for
 *  Indonesian, Hebrew and Yiddish. */
internal fun serverLanguage(tag: String): String? = when (val bare = tag.substringBefore('-').substringBefore('_').lowercase()) {
    "" -> null
    "in" -> "id"
    "iw" -> "he"
    "ji" -> "yi"
    else -> bare
}

/** Letters and digits alone, with their accents: the server can drop an emoji or a space from text it didn't translate
 *  (iOS `wordsOnly`). */
internal fun wordsOnly(text: String): String {
    val kept = StringBuilder()
    var keptLast = false
    java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFC).codePoints().forEach { code ->
        keptLast = when (Character.getType(code).toByte()) {
            Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> keptLast
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> Character.isLetter(code)
        }
        if (keptLast) kept.appendCodePoint(code)
    }
    return kept.toString()
}
