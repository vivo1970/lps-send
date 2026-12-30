package local.lpssend

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * The settings form (assets/settings.html) in a WebView, served by SettingsServer inside the phone. The same page opens
 * from a computer on the network when [Web] enabled = true. When the page cannot run, the plain text editor opens.
 */
class SettingsActivity : Activity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsServer.ensure(this)
        val url = SettingsServer.localUrl()
        if (url == null) {
            startActivity(Intent(this, ConfigActivity::class.java))
            finish()
            return
        }
        val w = WebView(this)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = false
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        // The passwords of the form are settings of this app, not logins of the user: without this, Android offers to
        // save them in the user's password manager (Google, Samsung Pass), with the server address as the user name.
        w.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "127.0.0.1") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.toString()))) } catch (_: Exception) {}
                return true                                // other addresses: the browser, never inside this page
            }
        }
        setContentView(w)
        web = w
        title = "Live Photo Show Send settings"
        w.loadUrl(url)                                     // the token changes at each start of the app: never a saved page
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web
        if (w != null && w.canGoBack()) w.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
