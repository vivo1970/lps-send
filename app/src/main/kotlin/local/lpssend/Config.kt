package local.lpssend

import java.util.Locale

/**
 * All settings of Live Photo Show Send. Every error found while parsing is blocking ("Line n: ..."): the app does
 * not send until the file is corrected. Warnings (Problem.WARNING) are shown but do not block.
 */
class Config {
    // [Server]
    var address = "192.168.50.1"            // IPv4 address or name of the FTP server
    var port = 21
    var user = "camera"
    var password = "camera"
    var folder = ""                         // folder on the server, "" = the folder after login
    var timeoutSeconds = 10

    // [Photos]
    var location = DEFAULT_LOCATION         // MediaStore relative path of the camera's photos
    var extensions: List<String> = listOf("jpg", "jpeg")
    var sendNewestAtStart = false

    // [Device]
    var deviceName = ""                     // "" = the phone model

    // [Web]: the settings page from a PC on the network (inside the app it always works)
    var webEnabled = true
    var webPort = 8080
    var webPassword = DEFAULT_WEB_PASSWORD   // empty in the file = DEFAULT_WEB_PASSWORD

    /** The settings page still has the password that every Live Photo Show device starts with. */
    val webDefaultPassword: Boolean get() = webPassword == DEFAULT_WEB_PASSWORD

    /** MediaStore RELATIVE_PATH value with trailing slash, e.g. "DCIM/Camera/". */
    val relativePath: String
        get() = location.trim().replace('\\', '/').trim('/') + "/"

    /** The address as an IPv4 literal (4 bytes), or null for a name. */
    val addressBytes: ByteArray?
        get() = ipv4(address)

    companion object {
        /** Before Android 10 there is no RELATIVE_PATH column: the same value from the file path [data] under the shared storage
         *  [root] ("/storage/emulated/0/DCIM/Camera/a.jpg" -> "DCIM/Camera/"), or null when the file is not under it. */
        fun relativePathOf(data: String, root: String): String? {
            val r = root.trimEnd('/') + "/"
            if (!data.startsWith(r)) return null
            val rest = data.substring(r.length)
            val slash = rest.lastIndexOf('/')
            return if (slash < 0) "" else rest.substring(0, slash + 1)
        }

        const val FILE_NAME = "lps-send.ini"
        const val DEFAULT_LOCATION = "DCIM/Camera"
        const val MAX_DEVICE_NAME = 40
        /** [Web] password: the same on every Live Photo Show device until the user changes it; empty means it too. */
        const val DEFAULT_WEB_PASSWORD = "livephotoshow"
        const val MIN_WEB_PASSWORD = 4
        const val MAX_WEB_PASSWORD = 64

        /** Why a [Web] password cannot be used, or "": empty (= the default) or 4 to 64 characters of any kind
         *  (letters, accented letters, digits, symbols, spaces), but no control characters. As in Live Photo Show Basic. */
        fun webPasswordProblem(pw: String): String {
            if (pw.isEmpty()) return ""
            val n = pw.codePointCount(0, pw.length)            // characters, as Python counts them
            if (n < MIN_WEB_PASSWORD || n > MAX_WEB_PASSWORD) return "must be $MIN_WEB_PASSWORD to $MAX_WEB_PASSWORD characters."
            if (pw.any { it < ' ' || it == '\u007f' }) return "must not contain control characters (letters, digits, symbols and spaces are all right)."
            return ""
        }

        /** Parses the text; every entry added to [errors] is a blocking error, in file order (warnings are left out). */
        fun parse(text: String, errors: MutableList<String>): Config {
            val (c, problems) = check(text)
            for (p in problems) if (p.isError) errors.add(p.text)
            return c
        }

        /** File types that Live Photo Show Basic can show (HEIC/HEIF only on Windows and Android). */
        val KNOWN_EXTENSIONS = listOf("jpg", "jpeg", "heic", "heif", "hif")
        val HEIC_EXTENSIONS = listOf("heic", "heif", "hif")

        /**
         * Parses the text: the settings and every problem, errors and warnings, in file order, each attached to its
         * setting (docs/SETTINGS-DESIGN.md). The codes of the warnings are the ids of the rules of the schema.
         */
        fun check(text: String): Pair<Config, List<Problem>> {
            val ini = IniFile.parse(text)
            val c = Config()
            val p = ArrayList<Problem>()
            fun add(s: String, k: String, code: String, msg: String, level: String = Problem.ERROR) {
                p.add(Problem(s, k, ini.line(s, k), level, code, msg))
            }

            ini.get("Server", "address")?.trim()?.let { raw ->
                val v = raw.removePrefix("ftp://").trimEnd('/')
                when {
                    v.isEmpty() -> add("Server", "address", "empty", "is empty: write the address of the FTP server (Raspberry Pi: 192.168.50.1).")
                    Regex("^[0-9.]+$").matches(v) -> {
                        val b = ipv4(v)
                        if (b == null) add("Server", "address", "invalid", "= '$raw' is not a valid IPv4 address.")
                        else c.address = b.joinToString(".") { (it.toInt() and 0xFF).toString() }
                    }
                    Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$").matches(v) -> c.address = v
                    else -> add("Server", "address", "invalid", "= '$raw': write the address of the FTP server, for example 192.168.50.1.")
                }
            }
            c.port = int(ini, "Server", "port", c.port, 1, 65535, p)
            ini.get("Server", "user")?.let {
                when {
                    it.isBlank() -> add("Server", "user", "empty", "is empty: write the FTP user (Live Photo Show Basic: camera).")
                    it.trim().contains(' ') -> add("Server", "user", "spaces", "must be one word without spaces.")
                    else -> c.user = it.trim()
                }
            }
            ini.get("Server", "password")?.let { c.password = it }
            ini.get("Server", "folder")?.let { raw ->
                val f = raw.trim().replace('\\', '/')
                if (f.split('/').any { it == ".." }) add("Server", "folder", "invalid", "= '$raw' must not contain '..'.")
                else c.folder = f
            }
            c.timeoutSeconds = int(ini, "Server", "timeout_seconds", c.timeoutSeconds, 2, 120, p)

            ini.get("Photos", "location")?.let { raw ->
                val f = raw.trim().replace('\\', '/').trim('/')
                when {
                    f.isEmpty() -> c.location = DEFAULT_LOCATION
                    f.split('/').any { it == ".." || it == "." } -> add("Photos", "location", "invalid", "= '$raw' must be a folder of the phone such as DCIM/Camera.")
                    Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(f) ->
                        add("Photos", "location", "invalid", "= '$raw' must be a folder of the phone such as DCIM/Camera.")
                    else -> c.location = f
                }
            }
            ini.get("Photos", "extensions")?.let { raw ->
                val list = raw.split(',', ';', ' ').map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
                val unknown = list.filter { it !in KNOWN_EXTENSIONS }
                when {
                    list.isEmpty() -> add("Photos", "extensions", "empty", "is empty (example: jpg, jpeg).")
                    unknown.isNotEmpty() -> add("Photos", "extensions", "invalid",
                        "contains '${unknown.first()}' (allowed: ${KNOWN_EXTENSIONS.joinToString(", ")}).")
                    else -> {
                        c.extensions = list
                        if (list.any { it in HEIC_EXTENSIONS }) add("Photos", "extensions", "heic-not-on-pi",
                            "HEIC/HEIF photos are shown only by Live Photo Show Basic on Windows or Android (add them there too, " +
                                "in [Source] extensions); the Raspberry Pi shows JPEG only.", Problem.WARNING)
                    }
                }
            }
            c.sendNewestAtStart = bool(ini, "Photos", "send_newest_at_start", c.sendNewestAtStart, p)

            ini.get("Device", "name")?.let { raw ->
                val n = raw.trim()
                if (n.length > MAX_DEVICE_NAME || n.any { it < ' ' || it == '\u007f' })
                    add("Device", "name", "invalid", "must be at most $MAX_DEVICE_NAME characters (letters, digits, spaces and symbols).")
                else c.deviceName = n
            }
            c.webEnabled = bool(ini, "Web", "enabled", c.webEnabled, p)
            c.webPort = int(ini, "Web", "port", c.webPort, 1024, 65535, p)
            ini.get("Web", "password")?.let { pw ->
                val problem = webPasswordProblem(pw)
                val n = pw.codePointCount(0, pw.length)
                if (problem.isNotEmpty()) add("Web", "password", if (n < MIN_WEB_PASSWORD) "short" else if (n > MAX_WEB_PASSWORD) "long" else "invalid", problem)
                else c.webPassword = pw.ifEmpty { DEFAULT_WEB_PASSWORD }
            }

            for ((line, msg) in ini.problems()) {
                p.add(Problem(null, null, line, Problem.ERROR, if (msg.startsWith("unknown")) "unknown" else "syntax", msg))
            }
            return c to p.sortedBy { it.line }
        }

        /** "a.b.c.d" with numbers 0-255, else null. */
        fun ipv4(text: String): ByteArray? {
            val parts = text.trim().split('.')
            if (parts.size != 4) return null
            val b = ByteArray(4)
            for (i in 0..3) {
                val s = parts[i]
                if (s.isEmpty() || s.length > 3 || !s.all { it in '0'..'9' }) return null
                val n = s.toInt()
                if (n > 255) return null
                b[i] = n.toByte()
            }
            return b
        }

        private fun err(ini: IniFile, p: MutableList<Problem>, s: String, k: String, code: String, msg: String) {
            p.add(Problem(s, k, ini.line(s, k), Problem.ERROR, code, msg))
        }

        private fun bool(ini: IniFile, s: String, k: String, def: Boolean, p: MutableList<Problem>): Boolean {
            val v = ini.get(s, k) ?: return def
            return when (v.trim().lowercase(Locale.ROOT)) {
                "true", "yes", "on", "1" -> true
                "false", "no", "off", "0" -> false
                else -> { err(ini, p, s, k, "bool", "= '$v' must be true or false."); def }
            }
        }

        private fun int(ini: IniFile, s: String, k: String, def: Int, min: Int, max: Int, p: MutableList<Problem>): Int {
            val v = ini.get(s, k) ?: return def
            val n = v.trim().toIntOrNull() ?: run { err(ini, p, s, k, "number", "= '$v' is not a whole number."); return def }
            if (n < min || n > max) { err(ini, p, s, k, "range", "= $n must be between $min and $max."); return n.coerceIn(min, max) }
            return n
        }
    }
}

val DEFAULT_INI = """; Live Photo Show Send settings.
; Sends each new photo of the camera to the FTP server of Live Photo Show Basic (or any FTP server) as soon as it is
; taken. Only the newest photo is sent: photos taken while an upload is running are skipped, except the newest.
; Edit it with the Settings button (a form; "Expert mode" shows this text), from a computer on the network ([Web]),
; or on a computer over USB: Android/data/com.andreavivoda.lps.send/files/lps-send.ini

[Server]
; The FTP server that receives the photos, usually the built-in FTP server of Live Photo Show Basic:
;   Raspberry Pi: this phone joins the Pi's Wi-Fi (LPS-Basic); the Pi's address is 192.168.50.1.
;   Windows: the computer joins this phone's hotspot, or both are on the same Wi-Fi; write the computer's
;            address shown on the start screen of Live Photo Show Basic.
; A Wi-Fi without Internet (such as the Pi's) is fine: the photos go to the Wi-Fi network of this address even
; when the phone uses mobile data for the Internet.
address = 192.168.50.1
; port, user and password: as in [FTP server] of Live Photo Show Basic (Raspberry Pi and Windows: 21, camera, camera).
port = 21
user = camera
password = camera
; Folder on the server: empty = the folder the server opens after the login (the photo folder of Live Photo Show Basic).
folder =
; Seconds to wait for the server before trying again (2 - 120).
timeout_seconds = 10

[Photos]
; The phone folder where the camera app saves the photos (Samsung, Google and most phones: DCIM/Camera).
location = DCIM/Camera
; File types sent. jpg, jpeg: the photos of most phones. heic, heif: only for Live Photo Show Basic on Windows or
; Android (add them there too, in [Source] extensions); the Raspberry Pi shows JPEG only: set the camera to JPEG
; (on Samsung: Camera settings, Picture formats, HEIF pictures off).
extensions = jpg, jpeg
; false = only photos taken after Start; true = at Start, send the newest photo already in the folder.
send_newest_at_start = false

[Device]
; The name of this phone on the settings page (useful with many phones). Empty = the phone model.
name =

[Web]
; The settings page from a computer on the same network (for example to set up many phones from one PC).
; Inside the app the page always works. true = also from the network, at http://<address of this phone>:<port>/
enabled = true
; Port of the page (1024 - 65535).
port = 8080
; Password of the page on the network (any user name): 4 to 64 characters of any kind. Every Live Photo Show
; device starts with livephotoshow (empty = livephotoshow too): change it, everyone can know it.
password = livephotoshow
"""
