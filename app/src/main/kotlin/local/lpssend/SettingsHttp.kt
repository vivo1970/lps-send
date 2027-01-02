package local.lpssend

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Semaphore

/**
 * The small HTTP server of the settings page (docs/SETTINGS-DESIGN.md of Live Photo Show Basic), without Android classes
 * (the same as in Live Photo Show Basic).
 *
 * Who may ask:
 * - inside the app (the WebView, address 127.0.0.1): the token made at each start, sent as the header X-LPS-Token;
 * - from the network: only when [Access.network] is on (a page password is set), only from private addresses (local
 *   network, hotspot), with HTTP Basic authentication (any user name, the [Web] password).
 * Every POST needs the header X-LPS: 1 (and a JSON body when it has one), so that another web site open in the same
 * browser cannot send one (the browser refuses such a request to another address without asking this server first).
 */
class SettingsHttp(
    private val api: (method: String, path: String, body: String) -> Reply,
    private val page: ByteArray,
    private val files: Map<String, Pair<String, ByteArray>>,     // public files: path -> (type, content), e.g. the logo
    val token: String,
    private val access: () -> Access,
) {
    /** [network]: the page answers to the network; [password]: the page password ("" = none). */
    data class Access(val network: Boolean, val password: String)

    class Request(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
        val remote: InetAddress,
    )

    class Reply(val code: Int, val type: String, val body: ByteArray, val headers: Map<String, String> = emptyMap())

    @Volatile private var local: ServerSocket? = null      // 127.0.0.1, free port: the WebView of the app
    @Volatile private var net: ServerSocket? = null        // all addresses, [Web] port: computers on the network
    private val slots = Semaphore(MAX_CONNECTIONS)

    /** The port inside the phone, 0 when stopped. */
    val localPort: Int get() = local?.localPort ?: 0

    /** The port on the network, 0 when the page does not answer to the network. */
    val networkPort: Int get() = net?.localPort ?: 0

    /** Starts the listener inside the phone (once); returns its port. */
    @Synchronized
    fun startLocal(): Int {
        if (local == null) {
            val s = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            local = s
            launch(s)
        }
        return localPort
    }

    /**
     * The listener on the network: on at [wantedPort] (or one of the next ports when another program uses it), or off.
     * Returns the port, 0 when off or when no port could be opened.
     */
    @Synchronized
    fun setNetwork(on: Boolean, wantedPort: Int): Int {
        val now = net
        if (on && now != null && !now.isClosed && now.localPort in wantedPort until wantedPort + PORT_TRIES) return now.localPort
        try { now?.close() } catch (_: Exception) {}
        net = null
        if (!on) return 0
        for (p in wantedPort until (wantedPort + PORT_TRIES).coerceAtMost(65536)) {
            val s = try { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p), 16) } } catch (e: Exception) { null } ?: continue
            net = s
            launch(s)
            return p
        }
        return 0
    }

    @Synchronized
    fun stop() {
        for (s in listOf(local, net)) try { s?.close() } catch (_: Exception) {}
        local = null
        net = null
    }

    private fun launch(s: ServerSocket) =
        Thread({ acceptLoop(s) }, "LPS-Send-settings").apply { isDaemon = true; start() }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (e: Exception) { break }
            if (!slots.tryAcquire()) { try { c.close() } catch (_: Exception) {}; continue }
            Thread({
                try { serve(c) } catch (_: Exception) {} finally { slots.release(); try { c.close() } catch (_: Exception) {} }
            }, "LPS-Send-settings-client").apply { isDaemon = true; start() }
        }
    }

    private fun serve(c: Socket) {
        c.soTimeout = 15000
        val input = BufferedInputStream(c.getInputStream())
        val req = read(input, c.inetAddress)
        val reply = if (req == null) text(400, "Bad request") else respond(req)
        val out = c.getOutputStream()
        val head = StringBuilder()
        head.append("HTTP/1.1 ${reply.code} ${reason(reply.code)}\r\n")
        head.append("Content-Type: ${reply.type}\r\n")
        head.append("Content-Length: ${reply.body.size}\r\n")
        head.append("Connection: close\r\n")
        if (!reply.headers.containsKey("Cache-Control")) head.append("Cache-Control: no-store\r\n")
        head.append("X-Content-Type-Options: nosniff\r\n")
        head.append("X-Frame-Options: DENY\r\n")
        head.append("Referrer-Policy: no-referrer\r\n")
        head.append("Content-Security-Policy: default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'\r\n")
        for ((k, v) in reply.headers) head.append("$k: $v\r\n")
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        if (req?.method != "HEAD") out.write(reply.body)
        out.flush()
    }

    /** Who is asking, what is asked: the page, the API, or a refusal. Public for the host checks. */
    fun respond(req: Request): Reply {
        val path = req.path
        val isApi = path.startsWith("/api/")
        files[path]?.let { (type, data) ->                  // the logo is not secret: browsers may ask without the password
            if (req.method != "GET" && req.method != "HEAD") return text(405, "Method not allowed")
            if (!req.remote.isLoopbackAddress && !isPrivate(req.remote)) return text(403, "Only from the local network.")
            return Reply(200, type, data, mapOf("Cache-Control" to "max-age=86400"))
        }
        if (path != "/" && path != "/index.html" && !isApi) return text(404, "Not found")
        if (req.method != "GET" && req.method != "HEAD" && !(isApi && req.method == "POST")) return text(405, "Method not allowed")

        val a = access()
        val local = req.remote.isLoopbackAddress
        val tokenOk = local && constantEquals(req.headers["x-lps-token"] ?: "", token)
        if (!(local && (!isApi || tokenOk))) {
            // from the network (or a program of the phone without the token): the page password
            if (!local && !isPrivate(req.remote)) return text(403, "Only from the local network.")
            if (!a.network || a.password.isEmpty()) {
                return json(403, if (local) "Open the settings from the app (Settings)." else
                    "The settings page is not allowed from the network: in the app, Settings, turn on 'Allow from the network'.")
            }
            if (!passwordOk(req.headers["authorization"], a.password)) {
                if (req.headers.containsKey("authorization")) Thread.sleep(FAILED_LOGIN_DELAY_MS)
                return Reply(401, "text/plain; charset=utf-8", "Password needed.".toByteArray(),
                    mapOf("WWW-Authenticate" to "Basic realm=\"Live Photo Show Send\", charset=\"UTF-8\""))
            }
        }
        if (!isApi) return Reply(200, "text/html; charset=utf-8", page)
        if (req.method == "POST") {
            val type = (req.headers["content-type"] ?: "").lowercase(Locale.ROOT)
            if (req.headers["x-lps"] != "1" || (req.body.isNotEmpty() && !type.startsWith("application/json")))
                return json(403, "Refused: not sent by the settings page.")
        }
        return api(if (req.method == "HEAD") "GET" else req.method, path, req.body)
    }

    companion object {
        const val MAX_BODY = 512 * 1024
        const val MAX_HEAD = 16 * 1024
        const val MAX_CONNECTIONS = 16
        const val PORT_TRIES = 20
        const val FAILED_LOGIN_DELAY_MS = 1000L

        fun text(code: Int, msg: String) = Reply(code, "text/plain; charset=utf-8", msg.toByteArray(Charsets.UTF_8))

        fun json(code: Int, error: String) = Reply(code, "application/json; charset=utf-8", Json.write(mapOf("error" to error)).toByteArray(Charsets.UTF_8))

        fun reason(code: Int) = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 409 -> "Conflict"; 413 -> "Payload Too Large"; 422 -> "Unprocessable Entity"
            500 -> "Internal Server Error"
            else -> "Error"
        }

        /** Local network, hotspot or link-local: 10/8, 172.16/12, 192.168/16, 169.254/16, fc00::/7, fe80::/10. */
        fun isPrivate(a: InetAddress): Boolean =
            a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
                (a is Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC)

        fun passwordOk(header: String?, password: String): Boolean {
            if (header == null || password.isEmpty() || !header.startsWith("Basic ", ignoreCase = true)) return false
            val decoded = try { String(Base64Text.decode(header.substring(6).trim()), Charsets.UTF_8) } catch (e: Exception) { return false }
            val colon = decoded.indexOf(':')
            return colon >= 0 && constantEquals(decoded.substring(colon + 1), password)
        }

        fun constantEquals(a: String, b: String): Boolean =
            b.isNotEmpty() && MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

        /** Reads one request; null when it is malformed or too large. */
        fun read(input: InputStream, remote: InetAddress): Request? {
            val head = ByteArrayOutputStream()
            var last4 = 0
            while (true) {
                val b = input.read()
                if (b < 0) return null
                head.write(b)
                last4 = (last4 shl 8) or b
                if (last4 == 0x0D0A0D0A) break
                if (head.size() > MAX_HEAD) return null
            }
            val lines = head.toString("ISO-8859-1").split("\r\n")
            val first = lines[0].split(' ')
            if (first.size != 3 || !first[2].startsWith("HTTP/")) return null
            val headers = HashMap<String, String>()
            for (l in lines.drop(1)) {
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase(Locale.ROOT)] = l.substring(i + 1).trim()
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            if (length < 0 || length > MAX_BODY) return null
            val body = ByteArray(length)
            var n = 0
            while (n < length) {
                val r = input.read(body, n, length - n)
                if (r < 0) return null
                n += r
            }
            val path = first[1].substringBefore('?').substringBefore('#')
            return Request(first[0].uppercase(Locale.ROOT), path, headers, String(body, Charsets.UTF_8), remote)
        }
    }
}


/** Base64 of the Authorization header (RFC 4648, with padding): java.util.Base64 exists on Android only from 8.0. */
object Base64Text {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(data: ByteArray): String {
        val out = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 shr 2]).append(ALPHABET[((b0 and 3) shl 4) or (b1 shr 4)])
            out.append(if (i + 1 < data.size) ALPHABET[((b1 and 15) shl 2) or (b2 shr 6)] else '=')
            out.append(if (i + 2 < data.size) ALPHABET[b2 and 63] else '=')
            i += 3
        }
        return out.toString()
    }

    /** The bytes of [text]; IllegalArgumentException when it is not Base64. */
    fun decode(text: String): ByteArray {
        val body = text.trimEnd('=')
        require(text.length - body.length <= 2 && body.length % 4 != 1) { "not Base64" }
        require(body.length == text.length || text.length % 4 == 0) { "not Base64" }
        val out = ByteArrayOutputStream(body.length * 3 / 4)
        var acc = 0
        var bits = 0
        for (c in body) {
            val v = ALPHABET.indexOf(c)
            require(v >= 0) { "not Base64" }
            acc = ((acc shl 6) or v) and 0xFFFF
            bits += 6
            if (bits >= 8) { bits -= 8; out.write((acc shr bits) and 0xFF) }
        }
        return out.toByteArray()
    }
}
