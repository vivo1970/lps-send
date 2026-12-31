package local.lpssend

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

/**
 * The settings form (assets/settings.html, the same page as in Live Photo Show Basic) in a WebView,
 * served by SettingsServer inside the phone. The same page opens from a computer on the network when a page password
 * is set ("Allow from the network"). When the page cannot run, the plain text editor (ConfigActivity) opens instead.
 */
class SettingsActivity : Activity() {
    private var web: WebView? = null
    private var pendingExport: String? = null                     // the text to write after the Save dialog
    private var fileCallback: ValueCallback<Array<Uri>>? = null   // Import: the file chosen for the page

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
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
        // save them in the user's password manager, with the server address as the user name.
        w.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "127.0.0.1") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true                                // other addresses (the website): the browser, never here
            }
        }
        w.webChromeClient = object : WebChromeClient() {   // also shows the confirm() questions of the page
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_IMPORT)
                    true
                } catch (e: Exception) { fileCallback = null; false }
            }
        }
        w.addJavascriptInterface(Native(), "LPSNative")
        // Android 15 and later draw the app behind the status bar, the navigation bar and the keyboard: keep the page clear
        w.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(w)
        web = w
        title = "Live Photo Show Send settings"
        w.loadUrl(url)                                     // the token changes at each start of the app: never a saved page
    }

    /** window.LPSNative of the page: Export with the system's Save dialog (the folder and the name). */
    inner class Native {
        @JavascriptInterface
        fun saveFile(name: String, text: String) {
            runOnUiThread {
                pendingExport = text
                try {
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name), REQUEST_EXPORT)
                } catch (e: Exception) {
                    pendingExport = null
                    Toast.makeText(this@SettingsActivity, "Not exported: $e", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_IMPORT -> {
                val uri = if (resultCode == RESULT_OK) data?.data else null
                fileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
                fileCallback = null
            }
            REQUEST_EXPORT -> {
                val text = pendingExport
                pendingExport = null
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (uri == null || text == null) { Toast.makeText(this, "Not exported.", Toast.LENGTH_SHORT).show(); return }
                val msg = try {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    "Settings exported."
                } catch (e: Exception) { Log.w("LPS-Send", "export: $e"); "Not exported: ${e.message}" }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web
        if (w == null) { @Suppress("DEPRECATION") super.onBackPressed(); return }
        // changes not saved yet: ask first (the page knows: the form, or the text in expert mode)
        w.evaluateJavascript("(function(){try{return expert ? document.getElementById('text').value !== savedText : dirty();}catch(e){return false;}})()") { r ->
            if (r != "true") { finish(); return@evaluateJavascript }
            AlertDialog.Builder(this)
                .setTitle("Changes not saved")
                .setMessage("Leave the settings without saving your changes?")
                .setPositiveButton("Leave") { _, _ -> finish() }
                .setNegativeButton("Stay", null)
                .show()
        }
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_IMPORT = 11
        private const val REQUEST_EXPORT = 12
    }
}
