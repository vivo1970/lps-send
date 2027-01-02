package local.lpssend

/**
 * Can the settings page (assets/settings-form.html) run in the WebView of this device? It needs Chrome 86 or later
 * (replaceChildren; ?? needs 80, CSS gap 84). An updated Android System WebView is 95 on Android 5, 106 on Android 6 and 119
 * on Android 7; older ones (never updated) open the plain text editor instead (ConfigActivity).
 */
object WebViewCheck {
    const val MIN_CHROME = 86

    /** The Chrome version of a WebView user agent ("... Chrome/95.0.4638.74 Mobile Safari/537.36"), or null. */
    fun chromeMajor(userAgent: String?): Int? =
        userAgent?.let { Regex("""\bChrome/(\d+)\.""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** "" when the page can run with [userAgent] (null: no WebView works), otherwise why the text editor opens. */
    fun refusal(userAgent: String?): String {
        val major = chromeMajor(userAgent)
        return when {
            userAgent == null -> "The settings page cannot open: Android System WebView does not work on this device."
            major == null -> "The settings page cannot open: the WebView of this device is not Android System WebView."
            major < MIN_CHROME -> "The settings page needs Android System WebView $MIN_CHROME or later: this device has $major."
            else -> ""
        }
    }
}
