package local.lpssend

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * What a scanned QR code means for the connection, without Android classes (checked on the computer):
 * the Wi-Fi QR code (blue card on the start screen of Live Photo Show Basic, standard "WIFI:" text that any phone
 * camera understands), the LPS Send QR code (green card, "ftp://user:password@address:port/") and the Settings
 * QR code (orange card, "http://...": the web page of Live Photo Show Basic, not for this app).
 */
sealed class QrInfo {
    /** [security]: "WPA" (WPA/WPA2), "SAE" (WPA3), "nopass" (open) or another value (not supported, such as WEP). */
    data class Wifi(val ssid: String, val password: String, val security: String, val hidden: Boolean) : QrInfo()
    data class Server(val address: String, val port: Int, val user: String, val password: String, val folder: String) : QrInfo()
    data class Settings(val url: String) : QrInfo()
    data class Other(val text: String) : QrInfo()

    companion object {
        fun parse(text: String): QrInfo {
            val t = text.trim()
            return when {
                t.startsWith("WIFI:", ignoreCase = true) -> wifi(t) ?: Other(t)
                t.startsWith("ftp://", ignoreCase = true) -> server(t) ?: Other(t)
                t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true) -> Settings(t)
                else -> Other(t)
            }
        }

        /** WIFI:T:WPA;S:name;P:password;H:true;; with \ ; , : " escaped by a backslash; fields in any order. */
        private fun wifi(t: String): Wifi? {
            val fields = HashMap<String, String>()
            var i = 5
            while (i < t.length) {
                val colon = t.indexOf(':', i)
                if (colon < 0) break
                val key = t.substring(i, colon).uppercase(Locale.ROOT)
                val value = StringBuilder()
                var j = colon + 1
                while (j < t.length && t[j] != ';') {
                    if (t[j] == '\\' && j + 1 < t.length) j++
                    value.append(t[j])
                    j++
                }
                if (key.isNotEmpty() && key !in fields) fields[key] = value.toString()
                i = j + 1
                while (i < t.length && t[i] == ';') i++
            }
            val ssid = fields["S"] ?: return null
            if (ssid.isEmpty()) return null
            val password = fields["P"] ?: ""
            val type = (fields["T"] ?: "").uppercase(Locale.ROOT)
            val security = when {
                type == "" || type == "NOPASS" -> if (password.isEmpty()) "nopass" else "WPA"
                type == "WPA" || type == "WPA2" -> "WPA"
                type == "SAE" || type == "WPA3" -> "SAE"
                else -> type
            }
            return Wifi(ssid, password, security, fields["H"].equals("true", ignoreCase = true))
        }

        /** ftp://user:password@address[:port][/folder], user and password percent-encoded (RFC 3986). */
        private fun server(t: String): Server? {
            var rest = t.substring(6)
            val slash = rest.indexOf('/')
            val path = if (slash >= 0) rest.substring(slash + 1) else ""
            rest = if (slash >= 0) rest.substring(0, slash) else rest
            val at = rest.lastIndexOf('@')
            val info = if (at >= 0) rest.substring(0, at) else ""
            val hostPort = if (at >= 0) rest.substring(at + 1) else rest
            val userText = if (at >= 0) info.substringBefore(':') else "anonymous"
            val passText = if (at >= 0 && info.contains(':')) info.substringAfter(':') else ""
            val colon = hostPort.lastIndexOf(':')
            val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
            val port = if (colon >= 0) hostPort.substring(colon + 1).toIntOrNull() ?: return null else 21
            if (host.isEmpty() || port !in 1..65535) return null
            val user = decode(userText) ?: return null
            val password = decode(passText) ?: return null
            val folder = decode(path)?.trim('/') ?: return null
            if (listOf(user, password, folder).any { s -> s.any { it == '\n' || it == '\r' } }) return null
            return Server(host, port, user, password, folder)
        }

        /** Percent-decoding as UTF-8; null for a broken escape. */
        fun decode(s: String): String? {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 >= s.length) return null
                    val b = s.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                    out.write(b)
                    i += 3
                } else {
                    out.write(c.toString().toByteArray(Charsets.UTF_8))
                    i++
                }
            }
            return out.toString("UTF-8")
        }
    }
}

object Connect {
    /**
     * A short text for an FTP problem, the same at each try: the system texts carry the local port, which changes at
     * each try ("failed to connect to /192.168.50.1 (port 21) from /192.168.1.230 (port 50454) after 10000ms").
     */
    fun problemText(e: Throwable, timeoutSeconds: Int): String {
        val m = e.message ?: ""
        return when {
            e is FtpReplyException -> m.trimEnd('.', ' ')
            e is java.net.UnknownHostException -> "the name is not known on the networks of this phone"
            e is java.net.SocketTimeoutException -> "no answer in $timeoutSeconds s: is the server on, and on a network of this phone?"
            m.contains("ECONNREFUSED") || m.contains("refused", ignoreCase = true) ->
                "the computer answers but refuses the connection: is the FTP server on, at this port?"
            m.contains("EHOSTUNREACH") || m.contains("ENETUNREACH") || e is java.net.NoRouteToHostException ->
                "the server cannot be reached from the networks of this phone"
            m.isNotEmpty() -> m.trimEnd('.', ' ')
            else -> e.javaClass.simpleName
        }
    }

    /**
     * Of the server addresses of one LPS Send QR code (Live Photo Show Basic shows up to two, one for each network),
     * the one on a network of this phone ([own]: address and prefix length of each own IPv4 address, Wi-Fi and
     * hotspot); the first one when none is. With a Wi-Fi QR code scanned too ([joiningWifi]) the first one: the
     * phone is about to change network, and Live Photo Show Basic lists the server address of its own Wi-Fi first.
     */
    fun chooseServer(servers: List<QrInfo.Server>, own: List<Pair<ByteArray, Int>>, joiningWifi: Boolean = false): QrInfo.Server? {
        if (joiningWifi) return servers.firstOrNull()
        return servers.firstOrNull { s -> Config.ipv4(s.address)?.let { a -> own.any { Subnet.contains(it.first, it.second, a) } } == true }
            ?: servers.firstOrNull()
    }

    /** The INI text with [Server] set to the scanned server; the comments and the other settings are kept. */
    fun applyServer(text: String, s: QrInfo.Server): String {
        var t = setValue(text, "Server", "address", s.address)
        t = setValue(t, "Server", "port", s.port.toString())
        t = setValue(t, "Server", "user", s.user)
        t = setValue(t, "Server", "password", s.password)
        t = setValue(t, "Server", "folder", s.folder)
        return t
    }

    /**
     * Sets key = value in [section] of an INI text: the line of the key is replaced (also a commented-out key is not
     * touched), else the key is added after the last setting of the section, else the section is added at the end.
     * A value with spaces at the ends or quotes at both ends is written in quotes (the reader removes one pair).
     */
    fun setValue(text: String, section: String, key: String, value: String): String {
        val nl = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.replace("\r\n", "\n").split('\n').toMutableList()
        val v = if (value != value.trim() || (value.length >= 2 && value.first() == '"' && value.last() == '"')) "\"$value\"" else value
        val newLine = if (v.isEmpty()) "$key =" else "$key = $v"
        var inSection = false
        var lastSetting = -1
        var sectionLine = -1
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.startsWith("[")) {
                if (inSection) break
                inSection = line.removePrefix("[").removeSuffix("]").trim().equals(section, ignoreCase = true)
                if (inSection) { sectionLine = i; lastSetting = i }
                continue
            }
            if (!inSection || line.isEmpty() || line[0] == ';' || line[0] == '#') continue
            val eq = line.indexOf('=')
            if (eq > 0 && line.substring(0, eq).trim().equals(key, ignoreCase = true)) {
                lines[i] = newLine
                return lines.joinToString(nl)
            }
            lastSetting = i
        }
        if (sectionLine >= 0) {
            lines.add(lastSetting + 1, newLine)
        } else {
            while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.size - 1)
            if (lines.isNotEmpty()) lines.add("")
            lines.add("[$section]")
            lines.add(newLine)
            lines.add("")
        }
        return lines.joinToString(nl)
    }
}
