package com.kachat.app.services.tokens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import com.kachat.app.MainActivity

/**
 * The order's hosted Stripe page (the `stripePage` of Trestly's `purchase` answer; iOS e99cde40
 * `StripePaymentPage`). iOS opens it in `SFSafariViewController`, where Apple Pay works; here it's a
 * tab of the phone's browser over K (a Custom Tab), where Google Pay works: a web view offers
 * neither. Only https Stripe hosts are taken (Stripe's onramp is served from crypto.link.com).
 */
data class StripePaymentPage(val url: String, val session: String) {
    companion object {
        private const val MAX_URL_CHARS = 2048

        fun parse(text: String, session: String): StripePaymentPage? {
            if (text.length > MAX_URL_CHARS) return null
            val uri = try { java.net.URI(text) } catch (e: Exception) { return null }
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (uri.rawUserInfo != null || uri.port != -1) return null
            val host = uri.host?.lowercase() ?: return null
            return if (isStripeHost(host)) StripePaymentPage(text, session) else null
        }

        fun isStripeHost(host: String): Boolean =
            listOf("link.com", "stripe.com").any { host == it || host.endsWith(".$it") }

        /** [buy] is this page's own order on [address], and it's paid: nothing is left to do there. */
        fun isPaid(page: StripePaymentPage?, buy: CardBuy?, address: String): Boolean =
            page != null && buy != null && buy.session == page.session && buy.address == address && buy.paidSeen == true
    }
}

/** Opens and closes the browser tab [StripePaymentPage] is shown in. */
object StripePaymentTab {
    private const val TAG = "CardBuy"
    /** What makes a browser show the link as a Custom Tab over K (androidx.browser's
     *  `CustomTabsIntent.EXTRA_SESSION`; no session is needed). A browser without them opens it as
     *  an ordinary page. */
    private const val EXTRA_SESSION = "android.support.customtabs.extra.SESSION"

    /** False when nothing on the phone opens it. */
    fun open(context: Context, page: StripePaymentPage): Boolean {
        val activity = activityOf(context) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(page.url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .putExtras(Bundle().apply { putBinder(EXTRA_SESSION, null as IBinder?) })
        return try {
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Stripe's page didn't open: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Back to K, which closes the tab over it. Android may refuse while another app is in front;
     *  the tab then stays until it's closed by hand. */
    fun close(context: Context) {
        val activity = activityOf(context) ?: return
        try {
            activity.startActivity(
                Intent(activity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Stripe's page wasn't closed: ${e.javaClass.simpleName}")
        }
    }

    private tailrec fun activityOf(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> activityOf(context.baseContext)
        else -> null
    }
}
