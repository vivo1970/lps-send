package local.lpssend

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * The settings page of this phone (docs/SETTINGS-DESIGN.md): the HTTP server of SettingsHttp with the settings file,
 * the schema and the page from the assets. It runs in the app's process while the app is open or sending: inside the
 * phone always (the Settings button opens it in a WebView), on the network when [Web] enabled = true.
 */
object SettingsServer {
    private const val TAG = "LPS-Send"
    private var http: SettingsHttp? = null
    @Volatile private var access = SettingsHttp.Access(false, "")
    private val main = Handler(Looper.getMainLooper())

    /** Starts the server (once) and applies the [Web] settings of the file. */
    @Synchronized
    fun ensure(context: Context) {
        val app = context.applicationContext
        val h = http ?: create(app).also { http = it }
        try { h.startLocal() } catch (e: Exception) { Log.e(TAG, "Settings page: ${e.message}") }
        apply(readConfig(app))
    }

    /** The page in the app's WebView: address inside the phone with the token, null when the server cannot run. */
    fun localUrl(): String? = http?.takeIf { it.localPort > 0 }?.let { "http://127.0.0.1:${it.localPort}/#token=${it.token}" }

    /** The addresses of the page on the network (one per Wi-Fi or hotspot of the phone); empty when not allowed. */
    fun networkUrls(): List<String> {
        val port = http?.networkPort ?: 0
        if (port == 0) return emptyList()
        val list = ArrayList<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) if (a is Inet4Address && a.isSiteLocalAddress) list.add("http://${a.hostAddress}:$port/")
            }
        } catch (_: Exception) {}
        return list.distinct()
    }

    /** The [Web] port asked for in the settings, when the page uses another one (that port was used by another program). */
    fun portNote(context: Context): String {
        val cfg = readConfig(context)
        val port = http?.networkPort ?: 0
        return if (cfg.webEnabled && port == 0) "The settings page cannot open port ${cfg.webPort} or the next ones."
        else if (cfg.webEnabled && port != cfg.webPort) "Port ${cfg.webPort} is used by another program: the page uses $port."
        else ""
    }

    @Synchronized
    private fun apply(cfg: Config) {
        val allowed = cfg.webEnabled && cfg.webPassword.isNotEmpty()
        access = SettingsHttp.Access(allowed, cfg.webPassword)
        try { http?.setNetwork(allowed, cfg.webPort) } catch (e: Exception) { Log.e(TAG, "Settings page on the network: ${e.message}") }
    }

    private fun readConfig(context: Context): Config =
        try { Config.check(SendService.configFile(context).readText()).first } catch (e: Exception) { Config() }

    private fun create(app: Context): SettingsHttp {
        val file = SendService.configFile(app)
        val store = object : SettingsApi.Store {
            override fun read(): String = if (file.exists()) file.readText() else DEFAULT_INI
            override fun write(text: String) {
                val tmp = File(file.parentFile, file.name + ".new")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
            }
        }
        val schema = app.assets.open("settings-schema.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val page = app.assets.open("settings.html").use { it.readBytes() }
        val version = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        val api = SettingsApi(schema, store, info = {
            val cfg = readConfig(app)
            mapOf(
                "product" to "lps-send", "name" to "Live Photo Show Send", "version" to version, "platform" to "android",
                "device_name" to cfg.deviceName.ifEmpty { "${Build.MANUFACTURER} ${Build.MODEL}".trim() },
                "saved_note" to "Saved. Sending restarts with the new settings when it is on.",
                "defaults_note" to "The phone name and the settings of this page are kept.",
            )
        }, onSaved = { before, after ->
            if (SendState.running) main.post { SendService.send(app, SendService.ACTION_RELOAD) }
            if (before.webEnabled != after.webEnabled || before.webPort != after.webPort || before.webPassword != after.webPassword) {
                main.postDelayed({ Thread { apply(after) }.start() }, 500)   // after the answer to the page is sent
            }
        })
        val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        return SettingsHttp(api, page, token) { access }
    }
}
