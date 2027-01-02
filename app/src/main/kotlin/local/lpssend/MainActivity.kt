package local.lpssend

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.drawable.GradientDrawable
import android.graphics.Bitmap
import android.widget.Button
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One screen, no scrolling for the buttons: the QR scan (Wi-Fi, LPS Send), the test of the FTP server, Start / Stop,
 * "Send newest photo now" and Settings, each with its state as a coloured dot. What can only work with a connected FTP
 * server stays grey (and does nothing) until the test succeeds. The sending itself runs in SendService, also with the
 * screen off or another app in front. After Start a message says to take the photos with the camera app now; while
 * sending, a red border blinks all around this screen.
 */
class MainActivity : Activity() {
    /** A coloured, rounded button with an optional second line (the state) and a coloured dot (red, yellow, green, grey). */
    private inner class StateButton(var title: String, var color: Int, val onTap: () -> Unit) : FrameLayout(this@MainActivity) {
        private val d = resources.displayMetrics.density
        private val button = Button(this@MainActivity)
        private val dot = View(this@MainActivity)
        init {
            button.isAllCaps = false
            button.textSize = 16f
            button.typeface = Typeface.DEFAULT
            button.minHeight = (56 * d).toInt()
            button.stateListAnimator = null          // no raised button: the dot is drawn above it
            dot.elevation = 8 * d
            button.setOnClickListener { onTap() }
            addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(dot, LayoutParams((22 * d).toInt(), (22 * d).toInt(), Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = (14 * d).toInt() })
            set(null, null, true)
        }

        fun onLongTap(action: () -> Unit) {
            button.setOnLongClickListener { action(); true }
        }

        /** [detail]: second line; [dotColor]: null = no dot; [active] false: grey and not pressable. */
        fun set(detail: String?, dotColor: Int?, active: Boolean) {
            val text = SpannableStringBuilder(title)
            text.setSpan(StyleSpan(Typeface.BOLD), 0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)   // the title bold, the state not
            if (!detail.isNullOrEmpty()) {
                text.append('\n').append(detail)
                text.setSpan(RelativeSizeSpan(0.78f), title.length + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            button.text = text
            button.isEnabled = active
            button.setTextColor(if (active) Color.WHITE else 0xFF8A8A8A.toInt())
            val fill = if (active) this.color else 0xFF303030.toInt()
            button.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = 8 * d
            }
            button.setPadding(((if (dotColor != null) 50 else 12) * d).toInt(), 0, (10 * d).toInt(), 0)
            dot.visibility = if (dotColor == null) View.GONE else View.VISIBLE
            if (dotColor != null) dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dotColor == GREEN) 0xFF00E676.toInt() else dotColor)   // brighter: also seen on the green buttons
                setStroke((3 * d).toInt(), Color.WHITE)
            }
        }
    }

    private lateinit var wifiBtn: StateButton
    private lateinit var sendBtn: StateButton
    private lateinit var testBtn: StateButton
    private lateinit var startBtn: StateButton
    private lateinit var nowBtn: StateButton
    private lateinit var settingsBtn: StateButton
    private lateinit var batteryBtn: StateButton
    private lateinit var status: TextView
    private lateinit var border: View                                  // the blinking red border while sending
    private var blink: ObjectAnimator? = null
    private val ui = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { show(); ui.postDelayed(this, 1000) }
    }
    private var afterPermission: (() -> Unit)? = null
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    @Volatile private var testing = false
    @Volatile private var testingAgain = false                         // the retest every few seconds: the last result stays
    @Volatile private var testResult: Triple<String, String?, String>? = null   // (server key, null = OK or the problem, server name)
    private var testTime = ""
    private var testAt = 0L
    private var scanned = ""                                           // what the last scan changed

    companion object {
        private const val REQ_SCAN = 10
        private const val REQ_WIFI = 11
        private const val GREEN = 0xFF27AE60.toInt()
        private const val DARK_GREEN = 0xFF1B6B3A.toInt()
        private const val BLUE = 0xFF2F80ED.toInt()
        private const val RED = 0xFFEB5757.toInt()
        private const val YELLOW = 0xFFF2C94C.toInt()
        private const val ORANGE = 0xFFF2994A.toInt()
        private const val GREY = 0xFF9E9E9E.toInt()
        private const val RETEST_MS = 20_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = SendService.configFile(this)
        if (!file.exists()) try { file.parentFile?.mkdirs(); file.writeText(DEFAULT_INI) } catch (_: Exception) { }

        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val gap = (8 * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3 / 2, pad, pad / 2)
            setBackgroundColor(Color.BLACK)
        }
        // the logo of Live Photo Show Send beside the name and the version
        val names = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, 0, 0)
            addView(TextView(this@MainActivity).apply {
                text = "Live Photo Show Send"
                textSize = 20f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@MainActivity).apply {
                text = "Version ${packageManager.getPackageInfo(packageName, 0).versionName}"
                textSize = 12f
                setTextColor(Color.GRAY)
            })
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, gap)
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.lps_send_logo)
                adjustViewBounds = true
                contentDescription = "Live Photo Show Send logo"
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, pad * 3)
            })
            addView(names)
        })

        fun lp(top: Int = gap) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = top }
        wifiBtn = StateButton("Wi-Fi", BLUE) { scan("wifi") }
        sendBtn = StateButton("LPS Send", GREEN) { scan("send") }
        // 1) the box "Scan QR codes" with its two buttons
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            background = GradientDrawable().apply { setStroke((2 * d).toInt(), 0xFF6A6A6A.toInt()); cornerRadius = 10 * d }
            addView(TextView(this@MainActivity).apply {
                text = "Scan QR codes"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(gap / 2, 0, 0, gap / 2)
            })
            addView(wifiBtn, lp(0))
            addView(sendBtn, lp())
        }, lp())
        // 2) the test of the FTP server
        testBtn = StateButton("Test connection", 0xFF455A64.toInt()) { testServer(true) }
        root.addView(testBtn, lp(gap * 3 / 2))
        // 3) Start / Stop sending
        startBtn = StateButton("Start sending", DARK_GREEN) {
            if (SendState.running) SendService.send(this, SendService.ACTION_STOP)
            else withChecks { SendService.send(this, SendService.ACTION_START); afterStart(0) }
        }
        root.addView(startBtn, lp())
        // 4) Send newest photo now / Settings, side by side and as high as each other
        nowBtn = StateButton("Send newest photo now", GREEN) { withChecks { SendService.send(this, SendService.ACTION_SEND_NOW) } }
        settingsBtn = StateButton("Settings", ORANGE) { startActivity(Intent(this, SettingsActivity::class.java)) }
        settingsBtn.onLongTap { showSettingsAddress() }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            addView(nowBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { rightMargin = gap / 2 })
            addView(settingsBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = gap / 2 })
        }, lp())
        // 5) background sending (battery optimization): always shown, with its state; tap to allow or to go back
        batteryBtn = StateButton("Background sending", 0xFF37474F.toInt()) { batteryTapped() }
        root.addView(batteryBtn, lp())
        // what is happening: last photo, problems (scrolls by itself if long; the buttons above stay in place)
        status = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE); setLineSpacing(0f, 1.1f); setPadding(gap / 2, gap, gap / 2, 0) }
        root.addView(ScrollView(this).apply { addView(status) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(TextView(this).apply {
            // the website is a link (opens the browser)
            val site = "www.andreavivoda.com"
            val all = "Copyright (c) 2026 Andrea Vivoda - MIT License - $site"
            text = SpannableStringBuilder(all).apply {
                val start = all.indexOf(site)
                setSpan(object : android.text.style.ClickableSpan() {
                    override fun onClick(widget: View) {
                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://$site/"))) } catch (_: Exception) { }
                    }
                }, start, start + site.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            setLinkTextColor(0xFF8AB4F8.toInt())
            textSize = 11f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, gap / 2, 0, 0)
        })
        // while sending: a red border blinks all around the screen (showBorder); touches go through it to the buttons
        border = View(this).apply {
            background = GradientDrawable().apply { setStroke((8 * d).toInt(), Color.RED) }
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        setContentView(FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(border, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        })
    }

    /** The red border while sending: blinking, or steady when the phone has animations turned off. */
    private fun showBorder(on: Boolean) {
        if (on == (border.visibility == View.VISIBLE)) return
        blink?.cancel()
        blink = null
        border.alpha = 1f
        border.visibility = if (on) View.VISIBLE else View.GONE
        if (on && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) blink = ObjectAnimator.ofFloat(border, View.ALPHA, 1f, 0.15f).apply {
            duration = 600
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    /** After Start: once the sending runs (the service starts it in a moment), the message about the camera app. */
    private fun afterStart(tries: Int) {
        ui.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            if (SendState.running) sendingOnMessage() else if (tries < 12) afterStart(tries + 1)
        }, 250)
    }

    private fun sendingOnMessage() {
        AlertDialog.Builder(this)
            .setTitle("Sending is on")
            .setMessage("Now switch to the camera app and take your photos.\n\n" +
                "Live Photo Show Send sends each new photo to the photo display as soon as it is taken, also with the " +
                "screen off or with the camera app in front. The red border on this screen shows that sending is on.\n\n" +
                "To stop, come back here and press Stop sending.")
            .setCancelable(false)
            .setPositiveButton("Open the camera") { _, _ -> openCamera() }
            .setNegativeButton("OK", null)
            .show()
    }

    private fun openCamera() {
        try { startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
        catch (e: Exception) { message("Camera", "No camera app was found: open your camera app yourself.", false) }
    }

    override fun onResume() {
        super.onResume()
        SettingsServer.ensure(this)
        ui.post(refresh)
    }

    /** Settings held: the address of the settings page on the network, with a QR code to open it from another device. */
    private fun showSettingsAddress() {
        SettingsServer.ensure(this)
        val urls = SettingsServer.networkUrls()
        val note = SettingsServer.portNote(this)
        if (urls.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Settings from a computer")
                .setMessage((if (note.isNotEmpty()) "$note\n\n" else "") + "To open the settings from a computer on the same network: press Settings, " +
                    "turn on \"Allow from the network\", then Save. Then hold Settings again for the address.")
                .setPositiveButton("Settings") { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton("Close", null).show()
            return
        }
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0) }
        box.addView(TextView(this).apply {
            text = "Open this address in the browser of a computer or tablet on the same network; the browser asks for " +
                "the page password (any user name)" +
                (if (SettingsServer.defaultPassword()) ": ${Config.DEFAULT_WEB_PASSWORD}, still the default, change it in Settings" else "") +
                ".\n\n" + urls.joinToString("\n") + (if (note.isNotEmpty()) "\n\n$note" else "")
            textSize = 15f
            setTextIsSelectable(true)
        })
        qrBitmap(urls.first(), (220 * d).toInt())?.let { bmp ->
            box.addView(ImageView(this).apply { setImageBitmap(bmp); setPadding(0, (12 * d).toInt(), 0, 0) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this).setTitle("Settings from a computer").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Close", null).show()
    }

    private fun qrBitmap(text: String, size: Int): Bitmap? = try {
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
        Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }
            setPixels(px, 0, m.width, 0, 0, m.width, m.height)
        }
    } catch (e: Exception) { null }

    override fun onPause() {
        ui.removeCallbacks(refresh)
        showBorder(false)                                              // shown again by show() when back
        super.onPause()
    }

    private fun scan(want: String) =
        startActivityForResult(Intent(this, ScanActivity::class.java).putExtra(ScanActivity.EXTRA_WANT, want), REQ_SCAN)

    private fun show() {
        val errors = ArrayList<String>()
        val cfg = try { Config.parse(SendService.configFile(this).readText(), errors) } catch (e: Exception) { Config() }
        val valid = errors.isEmpty()
        val own = Networks.own(this)
        val server = "${cfg.address}:${cfg.port}"

        // Wi-Fi: on a Wi-Fi, or the hotspot of this phone (the name needs the location permission: the address is shown)
        val wifi = own.filter { it.kind == "Wi-Fi" }
        val hotspot = own.filter { it.kind == "hotspot" }
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        when {
            wifi.isNotEmpty() -> wifiBtn.set("Connected, ${wifi.joinToString { it.text }}", GREEN, true)
            hotspot.isNotEmpty() -> wifiBtn.set("Hotspot on, ${hotspot.joinToString { it.text }}", GREEN, true)
            !wm.isWifiEnabled -> wifiBtn.set("Wi-Fi is off", RED, true)
            else -> wifiBtn.set("Not connected", RED, true)
        }
        // LPS Send: the server of the settings, and whether it is on a network of the phone
        val ownFor = if (valid) Networks.ownFor(this, cfg) else null
        when {
            !valid -> sendBtn.set("Settings have errors", RED, true)
            cfg.addressBytes == null -> sendBtn.set("$server (a name)", YELLOW, true)
            ownFor != null -> sendBtn.set("$server, user ${cfg.user}", GREEN, true)
            else -> sendBtn.set("$server, not on a network of this phone", RED, true)
        }

        // the test of the FTP server: started by itself when the settings change and every few seconds
        val key = serverKey(cfg)
        val t = testResult
        val tested = t != null && t.first == key
        if (valid && !testing && (!tested || System.currentTimeMillis() - testAt > RETEST_MS)) testServer(false)
        val connected = valid && tested && t.second == null
        when {
            testing && !(testingAgain && tested) -> testBtn.set("Testing $server...", YELLOW, true)
            !valid -> testBtn.set("Correct the settings first", RED, true)
            !tested -> testBtn.set("Not tested yet", YELLOW, true)
            t.second == null -> testBtn.set("Connected to $server" + (if (t.third.isNotEmpty()) " (${t.third.trimEnd('.', ' ').take(26)})" else ""), GREEN, true)
            else -> testBtn.set("Not connected to $server: ${t.second}", RED, true)
        }

        // Start / Stop: what it does is to watch the camera folder and send each new photo; the FTP connection itself
        // is opened for each photo
        showBorder(SendState.running)
        if (SendState.running) {
            val net = if (SendState.network.isNotEmpty()) " (${SendState.network})" else ""
            startBtn.title = "Stop sending"; startBtn.color = RED
            startBtn.set("Sending new photos to ${SendState.target}$net", if (SendState.problem.isEmpty()) GREEN else YELLOW, true)
        } else {
            startBtn.title = "Start sending"; startBtn.color = DARK_GREEN
            startBtn.set("Stopped. Sends each new photo of ${cfg.location} to $server", GREY, connected)
        }
        nowBtn.set(null, null, connected)
        val pageUrls = SettingsServer.networkUrls()
        settingsBtn.set(if (pageUrls.isNotEmpty()) "Also from a PC: hold for the address" else null, null, true)

        // background sending: shown whatever its state, with the way to change it
        if (ignoringBattery()) batteryBtn.set("Not limited: sending goes on with the screen off. Tap to change", GREEN, true)
        else batteryBtn.set("Limited by the battery saving: tap to allow", YELLOW, true)

        val sb = StringBuilder()
        if (SendState.running) {
            sb.append(if (SendState.lastSent.isEmpty()) "Waiting for a new photo." else "Last photo sent: ${SendState.lastSent}\nPhotos sent: ${SendState.sentCount}")
        } else if (SendState.lastSent.isNotEmpty()) sb.append("Last photo sent: ${SendState.lastSent}")
        if (SendState.problem.isNotEmpty()) sb.append("\n\n").append(SendState.problem)
        if (!valid) sb.append("\n\nThe settings have errors: open Settings.")
        if (!mediaAllowed()) sb.append("\n\nAccess to the photos is needed: Start asks for it.")
        if (scanned.isNotEmpty()) sb.append("\n\n").append(scanned)
        status.text = sb.toString().trim()
    }

    private fun serverKey(c: Config) = "${c.address}|${c.port}|${c.user}|${c.password}|${c.folder}"

    /** [manual]: the Test connection button (says why when the settings have errors); else started by itself. */
    private fun testServer(manual: Boolean) {
        val errors = ArrayList<String>()
        val cfg = try { Config.parse(SendService.configFile(this).readText(), errors) } catch (e: Exception) { errors.add(e.toString()); Config() }
        if (errors.isNotEmpty()) { if (manual) message("The settings have errors", errors.joinToString("\n\n"), false); return }
        if (testing) return
        testing = true
        testingAgain = !manual && testResult?.first == serverKey(cfg)   // same server: no "Testing..." that moves the buttons
        show()
        Thread {
            val r = Networks.test(this, cfg)
            ui.post {
                testResult = Triple(serverKey(cfg), r.problem, r.name)
                testTime = clock.format(Date())
                testAt = System.currentTimeMillis()
                testing = false
                show()
            }
        }.start()
    }

    // ---- background sending (battery optimization): without the exemption some phones stop the sending with the screen off

    private fun batteryTapped() {
        if (!ignoringBattery()) { askBattery(); return }
        AlertDialog.Builder(this).setTitle("Background sending is allowed")
            .setMessage("To go back to the phone's battery saving for this app: open the list, choose \"All apps\", " +
                "find ${getString(R.string.app_name)} and choose \"Optimize\". Sending with the screen off may then stop.")
            .setPositiveButton("Open the list") { _, _ ->
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                catch (e: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- the scanned QR codes

    @Deprecated("Activity result API of the platform: no AndroidX in this app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_SCAN -> if (resultCode == RESULT_OK) applyScan(data?.getStringArrayListExtra(ScanActivity.EXTRA_TEXTS).orEmpty())
            REQ_WIFI -> wifiAdded(resultCode, data)
        }
    }

    private var pendingWifi: QrInfo.Wifi? = null

    private fun applyScan(texts: List<String>) {
        val infos = texts.map { QrInfo.parse(it) }
        val wifis = infos.filterIsInstance<QrInfo.Wifi>().distinct()
        val servers = infos.filterIsInstance<QrInfo.Server>().distinct()
        if (servers.isNotEmpty()) {
            val own = Networks.own(this).map { it.address.address to it.prefix }
            val s = Connect.chooseServer(servers, own, joiningWifi = wifis.isNotEmpty())!!
            val file = SendService.configFile(this)
            val old = try { file.readText() } catch (e: Exception) { DEFAULT_INI }
            val text = Connect.applyServer(old, s)
            val errors = ArrayList<String>()
            Config.parse(text, errors)
            if (errors.isNotEmpty()) {
                message("The scanned server cannot be used", errors.joinToString("\n\n"), false)
            } else {
                try {
                    file.writeText(text)
                    scanned = "Set by the QR code at ${clock.format(Date())}."
                    if (SendState.running) SendService.send(this, SendService.ACTION_RELOAD)
                } catch (e: Exception) {
                    message("Cannot save the settings", e.toString(), false)
                }
            }
        }
        show()
        if (wifis.isNotEmpty()) joinWifi(wifis.first())
        else if (servers.isNotEmpty()) testServer(false)
    }

    /** Android 11+: the system dialog "Save this network?"; Android 10: the Wi-Fi list, with the password copied. */
    private fun joinWifi(w: QrInfo.Wifi) {
        pendingWifi = w
        if (Build.VERSION.SDK_INT >= 30) {
            val b = WifiNetworkSuggestion.Builder().setSsid(w.ssid)
            try {
                when (w.security) {
                    "WPA" -> b.setWpa2Passphrase(w.password)
                    "SAE" -> b.setWpa3Passphrase(w.password)
                    "nopass" -> {}
                    else -> { message("Wi-Fi not supported", "The Wi-Fi ${w.ssid} uses ${w.security}: join it in the Wi-Fi settings of the phone.", false); return }
                }
                if (w.hidden) b.setIsHiddenSsid(true)
                val list = arrayListOf(b.build())
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, list), REQ_WIFI)
                return
            } catch (e: Exception) {
                // a password Android does not accept here (length, characters): the Wi-Fi list below
            }
        }
        if (w.password.isNotEmpty()) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Wi-Fi password", w.password).apply {
                if (Build.VERSION.SDK_INT >= 33) description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            })
        }
        AlertDialog.Builder(this).setTitle("Join the Wi-Fi ${w.ssid}")
            .setMessage("Choose ${w.ssid} in the Wi-Fi list." + (if (w.password.isNotEmpty()) " The password is copied: paste it when asked." else ""))
            .setPositiveButton("Wi-Fi list") { _, _ -> openWifiList() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun wifiAdded(resultCode: Int, data: Intent?) {
        val w = pendingWifi ?: return
        pendingWifi = null
        if (resultCode != RESULT_OK) {
            show()
            return
        }
        val codes = if (Build.VERSION.SDK_INT >= 30) data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST).orEmpty() else emptyList()
        if (codes.isNotEmpty() && codes.all { it == Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED }) {
            message("The Wi-Fi was not saved", "Join ${w.ssid} in the Wi-Fi settings of the phone.", false)
            return
        }
        AlertDialog.Builder(this).setTitle("Wi-Fi ${w.ssid} saved")
            .setMessage("If the phone does not join it within a few seconds (it may prefer a Wi-Fi with Internet), " +
                "choose ${w.ssid} in the Wi-Fi list. If Android says it has no Internet, keep the connection: " +
                "the photos go to Live Photo Show Basic, the Internet goes through mobile data.\n\n" +
                "Then press Test connection.")
            .setPositiveButton("Wi-Fi list") { _, _ -> openWifiList() }
            .setNegativeButton("OK", null).show()
    }

    private fun openWifiList() {
        val panel = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS   // the panel: Android 10+
        try { startActivity(Intent(panel)) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
    }

    // ---- checks before sending: settings, photo access, notification

    private fun withChecks(action: () -> Unit) {
        val errors = ArrayList<String>()
        try { Config.parse(SendService.configFile(this).readText(), errors) } catch (e: Exception) { errors.add(e.toString()) }
        if (errors.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("The settings have errors").setMessage(errors.joinToString("\n\n"))
                .setPositiveButton("Settings") { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        val missing = ArrayList<String>()
        if (!mediaAllowed()) missing.addAll(mediaPermissions())
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isEmpty()) { action(); return }
        afterPermission = action
        requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val action = afterPermission
        afterPermission = null
        when {
            mediaAllowed() -> action?.invoke()
            Build.VERSION.SDK_INT >= 34 && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED ->
                message("All photos are needed", "Only some photos are allowed: new photos would not be seen. " +
                    "Allow all photos in the app's settings (Permissions, Photos and videos, Allow all).", true)
            else -> message("Access to the photos is needed", "Live Photo Show Send reads the new photos of the camera to send them. " +
                "Allow it in the app's settings (Permissions, Photos and videos).", true)
        }
    }

    private fun mediaPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= 34 -> listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun mediaAllowed(): Boolean = checkSelfPermission(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED

    private fun message(title: String, text: String, appSettings: Boolean) {
        val b = AlertDialog.Builder(this).setTitle(title).setMessage(text)
        if (appSettings) b.setPositiveButton("App settings") { _, _ ->
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }.setNegativeButton("Cancel", null) else b.setPositiveButton("OK", null)
        b.show()
    }

    // ---- battery optimization: without the exemption some phones stop the sending with the screen off

    private fun ignoringBattery() = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    @android.annotation.SuppressLint("BatteryLife")
    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
