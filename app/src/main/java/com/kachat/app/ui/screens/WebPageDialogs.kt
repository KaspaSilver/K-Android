package com.kachat.app.ui.screens

import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * A web page's own `alert()` and `confirm()` in K's in-app browser (iOS 1c54aa68 `WebPageDialogs`, audit 2026-12-10-3
 * L13: with no handler they did nothing).
 * - Each is answered exactly once ([Answer]): the default when the dialog goes away untapped or the browser closes.
 * - Only the site itself may show one (the frame's host is the page's), titled with that host as Safari does; anything
 *   else is answered "cancel" with nothing shown. After 3 dialogs in 10 s the page's dialogs stop showing, until a
 *   minute passes with none asked ([WebPageDialogLog]).
 * - `prompt()` is always refused: a page could ask for recovery words in K's look (audit 2026-12-10-4 U3).
 * - Main frame only (iOS `frame.isMainFrame`). WebView's `onJsAlert` doesn't say which frame asked; its `url` is the
 *   asking frame's own (Chromium's `AwJavaScriptDialogManager` passes the frame's last committed URL), so a
 *   cross-site frame, and an about:blank, srcdoc, data: or blob: one, already fails the host check. A frame from the
 *   site's own host can't be told apart that way, so [installMainFrameOnly] answers its dialogs inside it, as iPhone
 *   does (alert done, confirm false, prompt null), before any of its own script runs; on a WebView with no
 *   document-start scripts, [coverFrames] does the same from the main frame as each page loads.
 */
internal object WebPageDialogs {
    /** At document start in every frame: a frame that isn't the top one gets alert/confirm/prompt that answer at once
     *  and can't be put back (`top` itself can't be redefined by the page). */
    const val SUBFRAME_DIALOGS_SCRIPT: String =
        "(function(){if(window.top===window)return;" +
            "var d={alert:function(){},confirm:function(){return false;},prompt:function(){return null;}};" +
            "for(var k in d){try{Object.defineProperty(window,k,{value:d[k],writable:false,configurable:false});}catch(e){}}})();"

    /**
     * The closest K gets without a document-start script (WebView older than `DOCUMENT_START_SCRIPT`): run in the main
     * frame as each page starts and finishes loading ([coverFrames]), it gives every same-origin frame - and each one's
     * own frames - the same instant answers as [SUBFRAME_DIALOGS_SCRIPT], and keeps doing so for frames added or
     * reloaded later: a MutationObserver on each document, a load listener on each frame element, and a sweep every
     * 250 ms. A cross-origin frame can't be reached from here, and already fails the host check. The main frame's own
     * dialogs are left alone.
     */
    const val FRAMES_FALLBACK_SCRIPT: String =
        "(function(){" +
            "if(window.top!==window)return;" +
            "var d={alert:function(){},confirm:function(){return false;},prompt:function(){return null;}};" +
            "function fix(w){try{if(!w||w===window||w.__kcDialogs)return;" +
            "for(var k in d){try{Object.defineProperty(w,k,{value:d[k],writable:false,configurable:false});}catch(e){}}" +
            "try{Object.defineProperty(w,'__kcDialogs',{value:true});}catch(e){}}catch(e){}}" +
            "function hook(el){try{if(!el.__kcHooked){el.__kcHooked=true;" +
            "el.addEventListener('load',function(){cover(el.contentWindow);},true);}" +
            "cover(el.contentWindow);}catch(e){}}" +
            "function watch(w){try{var doc=w.document;if(!doc||doc.__kcWatched)return;doc.__kcWatched=true;" +
            "var scan=function(){try{var l=doc.querySelectorAll('iframe,frame');for(var i=0;i<l.length;i++)hook(l[i]);}catch(e){}};" +
            "new w.MutationObserver(scan).observe(doc,{childList:true,subtree:true,attributes:true,attributeFilter:['src','srcdoc']});" +
            "scan();}catch(e){}}" +
            "function cover(w){try{if(!w)return;void w.document;fix(w);watch(w);" +
            "for(var i=0;i<w.frames.length;i++)cover(w.frames[i]);}catch(e){}}" +
            "if(!window.__kcFramesSweep){window.__kcFramesSweep=true;setInterval(function(){cover(window);},250);}" +
            "cover(window);" +
            "})();"

    /** [FRAMES_FALLBACK_SCRIPT] in [view]'s main frame, where `DOCUMENT_START_SCRIPT` is missing ([installMainFrameOnly]
     *  said false). Called as a page starts and as it finishes loading. */
    fun coverFrames(view: WebView) {
        try {
            view.evaluateJavascript(FRAMES_FALLBACK_SCRIPT, null)
        } catch (e: Exception) {
            // the page is going: the next start covers the next one
        }
    }

    /** Before the first load. False when this WebView can't run a script at document start (WebView older than
     *  `DOCUMENT_START_SCRIPT`): then [coverFrames] stands in for it, from the page's own load events. */
    @android.annotation.SuppressLint("RequiresFeature")
    fun installMainFrameOnly(view: WebView): Boolean {
        val supported = try {
            androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        } catch (e: Exception) { false }
        if (!supported) return false
        return try {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(view, SUBFRAME_DIALOGS_SCRIPT, setOf("*"))
            true
        } catch (e: Exception) {
            false
        }
    }

    /** A page's dialog on screen. */
    class Shown(val title: String, val message: String, val isConfirm: Boolean, val answer: Answer)

    /** Answers the page exactly once; [sendDefault] when nothing else did (iOS `Answer`). */
    class Answer(private val result: JsResult, private val fallback: Boolean) {
        private var done = false

        fun send(ok: Boolean) {
            if (done) return
            done = true
            if (ok) result.confirm() else result.cancel()
        }

        fun sendDefault() = send(fallback)
    }

    /** The browser's chrome client: the page's dialogs go to [shown], one at a time. */
    fun chromeClient(log: WebPageDialogLog, shown: MutableState<Shown?>): WebChromeClient = object : WebChromeClient() {
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
            ask(view, url, message, result, isConfirm = false)

        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
            ask(view, url, message, result, isConfirm = true)

        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
            result.cancel()
            return true
        }

        /** "Leave this page?" isn't asked: the page goes, as on iPhone, where it has no dialog. */
        override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        private fun ask(view: WebView, url: String?, message: String?, result: JsResult, isConfirm: Boolean): Boolean {
            // alert's answer is only "done"; confirm's untapped answer is false
            val answer = Answer(result, fallback = !isConfirm)
            val title = log.mayShow(url, view.url, System.currentTimeMillis())
            if (title == null || shown.value != null) {
                answer.sendDefault()
                return true
            }
            shown.value = Shown(title, message.orEmpty(), isConfirm, answer)
            return true
        }
    }
}

/**
 * Recent dialogs of one browser, for the 3-in-10-seconds limit (iOS 1c54aa68 `PageDialogLog`, audit 2026-12-10-4 U3,
 * 2026-12-10-5 L1, 2026-12-10-6 R10). Another site starts with a clean slate; the same site's pages share one count, so
 * a page can't reset it by changing its hash or reloading. A block lifts after a minute with none asked, so a kept-alive
 * page (Kasshi) isn't silenced for good. Pure.
 */
internal class WebPageDialogLog {
    private var origin: String? = null
    private val shown = ArrayList<Long>()
    private var blocked = false
    private var lastAsked: Long? = null

    /** The title for a dialog the frame at [frameUrl] may show over the page at [pageUrl] (the frame's host), or null
     *  when it may not: not the site's own host, or the page is over its limit. */
    fun mayShow(frameUrl: String?, pageUrl: String?, now: Long): String? {
        val frame = parse(frameUrl) ?: return null
        val host = frame.host?.takeIf { it.isNotEmpty() } ?: return null
        val site = parse(pageUrl)?.host?.lowercase() ?: return null
        if (host.lowercase() != site) return null
        val scheme = frame.scheme?.lowercase().orEmpty()
        val port = if (frame.port != -1) frame.port else if (scheme == "https") 443 else 80
        val pageOrigin = "$scheme://${host.lowercase()}:$port"
        if (origin != pageOrigin) {
            origin = pageOrigin
            shown.clear()
            blocked = false
        }
        try {
            // quiet for a minute: the block lifts; every ask while blocked starts that minute over
            val last = lastAsked
            if (blocked && last != null && now - last >= BLOCK_QUIET_MS) {
                blocked = false
                shown.clear()
            }
            if (blocked) return null
            shown.removeAll { now - it >= WINDOW_MS }
            if (shown.size >= MAX_IN_WINDOW) {
                blocked = true
                return null
            }
            shown.add(now)
            return host
        } finally {
            lastAsked = now
        }
    }

    private fun parse(url: String?): java.net.URI? =
        url?.let { try { java.net.URI(it) } catch (e: Exception) { null } }

    companion object {
        const val WINDOW_MS = 10_000L
        const val MAX_IN_WINDOW = 3
        const val BLOCK_QUIET_MS = 60_000L
    }
}

/** The page's dialog over the browser: the system-style alert, titled with the site's host. */
@Composable
internal fun WebPageDialogHost(state: MutableState<WebPageDialogs.Shown?>) {
    val shown = state.value
    // the browser going with a dialog up answers it, as WebView needs an answer
    DisposableEffect(Unit) {
        onDispose {
            state.value?.answer?.sendDefault()
            state.value = null
        }
    }
    if (shown == null) return
    fun answer(ok: Boolean?) {
        if (ok == null) shown.answer.sendDefault() else shown.answer.send(ok)
        if (state.value === shown) state.value = null
    }
    com.kachat.app.ui.theme.IosAlertDialog(
        onDismissRequest = { answer(null) },
        title = { Text(shown.title) },
        text = { Text(shown.message) },
        dismissButton = if (shown.isConfirm) {
            { TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.cancel), color = KaspaTeal) } }
        } else null,
        confirmButton = {
            TextButton(onClick = { answer(true) }) {
                Text(stringResource(R.string.ok), color = KaspaTeal, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

/**
 * "Couldn't reach <host>." with Try Again over a page that failed to load (iOS 1c54aa68 `WebPageFailureView`, audit
 * 2026-12-10-3 L13: it stayed blank).
 */
@Composable
internal fun WebPageFailure(host: String, onRetry: () -> Unit) {
    val colors = LocalAppColors.current
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            // over the blank page: touches stay here
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.a1c54_links_couldnt_reach, host),
                color = colors.textSecondary,
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.try_again), color = KaspaTeal, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
        }
    }
}
