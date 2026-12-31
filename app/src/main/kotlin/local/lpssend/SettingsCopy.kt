package local.lpssend

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64

/**
 * Copy settings to other devices (docs/SETTINGS-DESIGN.md of Live Photo Show Basic, section 8; the same rules as
 * SettingsCopy.kt there). The page in the browser cannot write into the page of another phone, so it asks this phone
 * (POST /api/copy) to send the settings to the page of each other phone, the way the form does it there
 * (GET /api/info, GET /api/values, POST /api/save), with the page password of that phone. Each phone checks the
 * settings itself and saves them only without errors. Only to phones with Live Photo Show Send and only to private
 * addresses.
 */
object SettingsCopy {
    const val TIMEOUT_MS = 8000
    const val MAX_TARGETS = 50

    /** (HTTP status, JSON answer or {}) of the page of another device; status 0 = cannot be reached. */
    fun interface Call {
        fun call(base: String, method: String, path: String, password: String, body: Map<String, Any?>?): Pair<Int, Map<*, *>>
    }

    private val TARGET = Regex("^http://(\\d{1,3}(?:\\.\\d{1,3}){3})(?::(\\d{1,5}))?/?$")

    /** http://<private IPv4>:<port> of a device of the Devices list, or null. */
    fun targetBase(url: String?): String? {
        val m = TARGET.matchEntire(url?.trim() ?: return null) ?: return null
        val ip = m.groupValues[1]
        if (ip.split('.').any { it.toInt() > 255 }) return null
        val a = try { InetAddress.getByName(ip) } catch (e: Exception) { return null }   // a literal address: no lookup
        if (!Discovery.isPrivate(a)) return null
        val port = m.groupValues[2].ifEmpty { "80" }.toInt()
        if (port !in 1..65535) return null
        return "http://$ip:$port"
    }

    const val MAX_ANSWER = 4 * 1024 * 1024

    /** Plain HTTP/1.1 over a socket. Android lets its own HTTP classes use plain http:// only to 127.0.0.1
     *  (res/xml/network_security_config.xml, kept for everything else); the pages of the other devices are plain
     *  http:// on the local network, with their page password. */
    val http = Call { base, method, path, password, body ->
        try { exchange(base, method, path, password, body) } catch (e: Exception) { 0 to emptyMap<String, Any?>() }
    }

    private fun exchange(base: String, method: String, path: String, password: String, body: Map<String, Any?>?): Pair<Int, Map<*, *>> {
        val m = Regex("^http://([0-9.]+):(\\d+)$").matchEntire(base) ?: return 0 to emptyMap<String, Any?>()
        val host = m.groupValues[1]
        val port = m.groupValues[2].toInt()
        val data = body?.let { Json.write(it).toByteArray(Charsets.UTF_8) }
        val deadline = System.nanoTime() + 3L * TIMEOUT_MS * 1_000_000
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName(host), port), TIMEOUT_MS)
            s.soTimeout = TIMEOUT_MS
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: $host:$port\r\n")
                .append("Authorization: Basic ").append(Base64.getEncoder().encodeToString("lps:$password".toByteArray(Charsets.UTF_8))).append("\r\n")
                .append("Accept: application/json\r\nConnection: close\r\n")
            if (data != null) head.append("Content-Type: application/json\r\nX-LPS: 1\r\nContent-Length: ${data.size}\r\n")
            else if (method == "POST") head.append("X-LPS: 1\r\nContent-Length: 0\r\n")
            head.append("\r\n")
            val out = BufferedOutputStream(s.getOutputStream())
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (data != null) out.write(data)
            out.flush()
            val inp = BufferedInputStream(s.getInputStream())
            fun line(): String {
                val b = ByteArrayOutputStream()
                while (true) {
                    if (System.nanoTime() > deadline) throw IOException("too slow")
                    val c = inp.read()
                    if (c < 0 || c == '\n'.code) break
                    if (b.size() > 8192) throw IOException("line too long")
                    b.write(c)
                }
                return String(b.toByteArray(), Charsets.ISO_8859_1).trimEnd('\r')
            }
            fun bytes(n: Int, to: ByteArrayOutputStream) {
                val buf = ByteArray(8192)
                var left = n
                while (left > 0) {
                    if (System.nanoTime() > deadline) throw IOException("too slow")
                    val r = inp.read(buf, 0, minOf(buf.size, left))
                    if (r < 0) throw IOException("answer cut short")
                    to.write(buf, 0, r)
                    left -= r
                }
            }
            val status = Regex("^HTTP/1\\.[01] (\\d{3})").find(line())?.groupValues?.get(1)?.toInt() ?: throw IOException("not HTTP")
            var length = -1
            var chunked = false
            for (i in 0 until 100) {
                val h = line()
                if (h.isEmpty()) break
                val name = h.substringBefore(':').trim().lowercase()
                val value = h.substringAfter(':', "").trim()
                if (name == "content-length") length = value.toIntOrNull() ?: throw IOException("bad length")
                if (name == "transfer-encoding" && value.lowercase().contains("chunked")) chunked = true
            }
            val raw = ByteArrayOutputStream()
            when {
                chunked -> while (true) {
                    val n = line().substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("bad chunk")
                    if (n == 0 || raw.size() + n > MAX_ANSWER) break
                    bytes(n, raw)
                    line()
                }
                length >= 0 -> if (length <= MAX_ANSWER) bytes(length, raw)
                else -> {
                    val buf = ByteArray(8192)
                    while (raw.size() < MAX_ANSWER && System.nanoTime() < deadline) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        raw.write(buf, 0, r)
                    }
                }
            }
            val answer = try { Json.parse(String(raw.toByteArray(), Charsets.UTF_8)) } catch (e: Exception) { null }
            return status to ((answer as? Map<*, *>) ?: emptyMap<String, Any?>())
        }
    }
    private fun result(url: String, device: String, status: String, count: Int, message: String) =
        linkedMapOf<String, Any?>("url" to url, "device_name" to device, "status" to status, "count" to count, "message" to message)

    /** Sends values ("Section.key" to text) to one device. status: copied, same, password, errors, other,
     *  unreachable, invalid. */
    fun copyTo(url: String, values: Map<*, *>, password: String, product: String, platform: String, call: Call = http): Map<String, Any?> {
        val base = targetBase(url) ?: return result(url, "", "invalid", 0, "not a device on the local network: $url")
        val pw = password.ifEmpty { Config.DEFAULT_WEB_PASSWORD }
        val (code, info) = call.call(base, "GET", "/api/info", pw, null)
        when (code) {
            0 -> return result(url, "", "unreachable", 0, "cannot be reached")
            401 -> return result(url, "", "password", 0, "wrong page password")
            200 -> {}
            else -> return result(url, "", "unreachable", 0, "answered $code")
        }
        val device = info["device_name"]?.toString() ?: ""
        if (info["product"] != product || info["platform"] != platform)
            return result(url, device, "other", 0, "another kind of device (${info["name"] ?: info["product"]}, ${info["platform"]})")
        repeat(2) {                                    // a second time when it was saved there meanwhile (409)
            val (c, now) = call.call(base, "GET", "/api/values", pw, null)
            val theirs = now["values"] as? Map<*, *>
            if (c != 200 || theirs == null) return result(url, device, "unreachable", 0, "cannot read its settings ($c)")
            val changes = LinkedHashMap<String, Any?>()
            for ((k, v) in values) if (v is String && theirs.containsKey(k) && theirs[k] != v) changes[k.toString()] = v
            if (changes.isEmpty()) return result(url, device, "same", 0, "already the same")
            val (s, saved) = call.call(base, "POST", "/api/save", pw, mapOf("revision" to (now["revision"] ?: ""), "changes" to changes))
            when (s) {
                409 -> {}
                200 -> return result(url, device, "copied", changes.size, "${changes.size} setting${if (changes.size == 1) "" else "s"} copied")
                422 -> {
                    val e0 = (saved["errors"] as? List<*>)?.firstOrNull() as? Map<*, *>
                    val first = (e0?.get("text") as? String)?.ifEmpty { null } ?: (e0?.get("message") as? String) ?: ""
                    return result(url, device, "errors", 0, "not saved: " + first.ifEmpty { "the settings have errors there" })
                }
                401 -> return result(url, device, "password", 0, "wrong page password")
                else -> return result(url, device, "unreachable", 0, "not saved ($s)")
            }
        }
        return result(url, device, "unreachable", 0, "changed there meanwhile: copy again")
    }

    /** /api/copy: {"targets": [url], "values": {...}, "password": ""} -> {"results": [...]}, or null for a bad body. */
    fun copyAll(body: Map<*, *>, product: String, platform: String, call: Call = http): Map<String, Any?>? {
        val targets = body["targets"] as? List<*> ?: return null
        val values = body["values"] as? Map<*, *> ?: return null
        val password = if (body.containsKey("password")) body["password"] as? String ?: return null else ""
        if (targets.isEmpty() || targets.size > MAX_TARGETS || targets.any { it !is String }) return null
        return mapOf("results" to targets.map { copyTo(it as String, values, password, product, platform, call) })
    }
}
