package local.lpssend

import java.util.Locale

/**
 * All settings of Live Photo Show Send. Every problem found while parsing is a blocking error ("Line n: ...");
 * the app does not send until the file is corrected.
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

    /** MediaStore RELATIVE_PATH value with trailing slash, e.g. "DCIM/Camera/". */
    val relativePath: String
        get() = location.trim().replace('\\', '/').trim('/') + "/"

    /** The address as an IPv4 literal (4 bytes), or null for a name. */
    val addressBytes: ByteArray?
        get() = ipv4(address)

    companion object {
        const val FILE_NAME = "lps-send.ini"
        const val DEFAULT_LOCATION = "DCIM/Camera"

        /** Parses the text; every entry added to [errors] is a blocking error, in file order. */
        fun parse(text: String, errors: MutableList<String>): Config {
            val ini = IniFile.parse(text)
            val c = Config()
            val p = ArrayList<Pair<Int, String>>()
            fun add(s: String, k: String, msg: String) { p.add(ini.line(s, k) to "[$s] $k $msg") }

            ini.get("Server", "address")?.trim()?.let { raw ->
                val v = raw.removePrefix("ftp://").trimEnd('/')
                when {
                    v.isEmpty() -> add("Server", "address", "is empty: write the address of the FTP server (Raspberry Pi: 192.168.50.1).")
                    Regex("^[0-9.]+$").matches(v) -> {
                        val b = ipv4(v)
                        if (b == null) add("Server", "address", "= '$raw' is not a valid IPv4 address.")
                        else c.address = b.joinToString(".") { (it.toInt() and 0xFF).toString() }
                    }
                    Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$").matches(v) -> c.address = v
                    else -> add("Server", "address", "= '$raw': write the address of the FTP server, for example 192.168.50.1.")
                }
            }
            c.port = int(ini, "Server", "port", c.port, 1, 65535, p)
            ini.get("Server", "user")?.let {
                if (it.trim().contains(' ')) add("Server", "user", "must be one word without spaces.") else c.user = it.trim()
            }
            ini.get("Server", "password")?.let { c.password = it }
            ini.get("Server", "folder")?.let { raw ->
                val f = raw.trim().replace('\\', '/')
                if (f.split('/').any { it == ".." }) add("Server", "folder", "= '$raw' must not contain '..'.")
                else c.folder = f
            }
            c.timeoutSeconds = int(ini, "Server", "timeout_seconds", c.timeoutSeconds, 2, 120, p)

            ini.get("Photos", "location")?.let { raw ->
                val f = raw.trim().replace('\\', '/').trim('/')
                when {
                    f.isEmpty() -> c.location = DEFAULT_LOCATION
                    f.split('/').any { it == ".." || it == "." } -> add("Photos", "location", "= '$raw' must be a folder of the phone such as DCIM/Camera.")
                    Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(f) ->
                        add("Photos", "location", "= '$raw' must be a folder of the phone such as DCIM/Camera.")
                    else -> c.location = f
                }
            }
            ini.get("Photos", "extensions")?.let { raw ->
                val list = raw.split(',', ';', ' ').map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
                if (list.isNotEmpty()) c.extensions = list else add("Photos", "extensions", "is empty (example: jpg, jpeg).")
            }
            c.sendNewestAtStart = bool(ini, "Photos", "send_newest_at_start", c.sendNewestAtStart, p)

            p.addAll(ini.problems())
            for ((line, msg) in p.sortedBy { it.first }) errors.add((if (line > 0) "Line $line: " else "") + msg)
            return c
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

        private fun err(ini: IniFile, p: MutableList<Pair<Int, String>>, s: String, k: String, msg: String) {
            p.add(ini.line(s, k) to "[$s] $k $msg")
        }

        private fun bool(ini: IniFile, s: String, k: String, def: Boolean, p: MutableList<Pair<Int, String>>): Boolean {
            val v = ini.get(s, k) ?: return def
            return when (v.trim().lowercase(Locale.ROOT)) {
                "true", "yes", "on", "1" -> true
                "false", "no", "off", "0" -> false
                else -> { err(ini, p, s, k, "= '$v' must be true or false."); def }
            }
        }

        private fun int(ini: IniFile, s: String, k: String, def: Int, min: Int, max: Int, p: MutableList<Pair<Int, String>>): Int {
            val v = ini.get(s, k) ?: return def
            val n = v.trim().toIntOrNull() ?: run { err(ini, p, s, k, "= '$v' is not a whole number."); return def }
            if (n < min || n > max) { err(ini, p, s, k, "= $n must be between $min and $max."); return n.coerceIn(min, max) }
            return n
        }
    }
}

val DEFAULT_INI = """; Live Photo Show Send settings.
; Sends each new photo of the camera to the FTP server of Live Photo Show Basic (or any FTP server) as soon as it is
; taken. Only the newest photo is sent: photos taken while an upload is running are skipped, except the newest.
; Edit this file with the Settings button, or on a computer over USB:
; Android/data/com.andreavivoda.lps.send/files/lps-send.ini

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
"""
