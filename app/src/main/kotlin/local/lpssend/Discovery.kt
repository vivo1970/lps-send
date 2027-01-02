package local.lpssend

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Finding the Live Photo Show programs on the local network (docs/SETTINGS-DESIGN.md of Live Photo Show Basic, step 6),
 * without Android classes. The same protocol as linux/lpsbasic/discovery.py and windows/src/Discovery.cs of Live Photo
 * Show Basic, and the same file as its Android app (only the package differs):
 * - request: the UDP datagram "LPS-DISCOVER 1" to port 48080, sent to the broadcast address of each network;
 * - reply: a UTF-8 JSON object sent back to the sender, for example
 *   {"lps_discovery":1,"product":"lps-basic","name":"Live Photo Show Basic","version":"0.3.4","platform":"android",
 *   "device_name":"Galaxy A50","port":8081}, where port is the TCP port of the settings page on the network;
 * - a program answers only while its settings page answers on the network, only to private, link-local or loopback
 *   addresses, at most 10 replies a second. The reply holds nothing secret: the page still asks for its password.
 */
class Discovery(private val fields: () -> Map<String, Any?>?) {
    private val sent = ArrayList<Double>()
    private val started = System.nanoTime()
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var thread: Thread? = null
    @Volatile private var stopping = false

    /** The reply to a datagram from this address, or null (not a request, not private, too many replies). */
    fun answer(data: ByteArray, length: Int, from: InetAddress, nowSeconds: Double): ByteArray? {
        if (String(data, 0, length, Charsets.ISO_8859_1).trim() != REQUEST || !isPrivate(from)) return null
        synchronized(sent) {
            sent.removeAll { nowSeconds - it >= 1.0 }
            if (sent.size >= MAX_REPLIES_PER_S) return null
            val f = fields() ?: return null
            sent.add(nowSeconds)
            return replyBytes(f)
        }
    }

    /** Starts answering on this UDP port (0 = any free port, for the tests); returns the port. */
    fun start(port: Int): Int {
        val s = DatagramSocket(null)
        try {
            s.reuseAddress = true          // Live Photo Show Basic and Send may run on the same phone
            s.bind(InetSocketAddress(port))
            s.soTimeout = 1000
        } catch (e: Exception) { s.close(); throw e }
        socket = s
        stopping = false
        thread = Thread({ loop(s) }, "LPS-discovery").apply { isDaemon = true; start() }
        return s.localPort
    }

    fun stop() {
        stopping = true
        socket?.close()
        try { thread?.join(3000) } catch (_: InterruptedException) {}
        socket = null
        thread = null
    }

    private fun loop(s: DatagramSocket) {
        val buf = ByteArray(512)
        while (!stopping) {
            val p = DatagramPacket(buf, buf.size)
            try { s.receive(p) } catch (e: SocketTimeoutException) { continue } catch (e: Exception) {
                if (stopping || s.isClosed) return
                Thread.sleep(500)
                continue
            }
            try {
                val reply = answer(p.data, p.length, p.address, (System.nanoTime() - started) / 1e9) ?: continue
                s.send(DatagramPacket(reply, reply.size, p.socketAddress))
            } catch (_: Exception) {}
        }
    }

    companion object {
        const val PORT = 48080
        const val MAX_REPLIES_PER_S = 10
        const val WAIT_MS = 1500
        const val MAX_TEXT = 80
        const val REQUEST = "LPS-DISCOVER 1"
        private val FIELDS = listOf("product", "name", "version", "platform", "device_name")

        /** 10/8, 172.16/12, 192.168/16, 169.254/16 (link-local) and 127/8 (this phone): IPv4 only. */
        fun isPrivate(a: InetAddress?): Boolean {
            if (a !is Inet4Address) return false
            val b0 = a.address[0].toInt() and 0xff
            val b1 = a.address[1].toInt() and 0xff
            return b0 == 10 || b0 == 127 || (b0 == 172 && b1 in 16..31) || (b0 == 192 && b1 == 168) || (b0 == 169 && b1 == 254)
        }

        private fun cut(s: String): String =
            if (s.length <= MAX_TEXT) s else s.substring(0, if (Character.isHighSurrogate(s[MAX_TEXT - 1])) MAX_TEXT - 1 else MAX_TEXT)

        private fun quote(s: String, sb: StringBuilder) {
            sb.append('"')
            for (c in s) when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
            sb.append('"')
        }

        /** The reply datagram: compact JSON with the fields in this order (the same bytes in every edition). */
        fun replyBytes(f: Map<String, Any?>): ByteArray {
            val sb = StringBuilder("{\"lps_discovery\":1")
            for (k in FIELDS) {
                sb.append(",\"").append(k).append("\":")
                quote(cut(f[k]?.toString() ?: ""), sb)
            }
            sb.append(",\"port\":").append((f["port"] as Number).toInt()).append('}')
            return sb.toString().toByteArray(Charsets.UTF_8)
        }

        /** A device from a reply datagram, or null when it is not a valid reply. */
        fun parseReply(data: ByteArray, length: Int, from: InetAddress): MutableMap<String, Any?>? {
            val text = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, 0, length)).toString()
            } catch (e: Exception) { return null }
            val o = (try { Json.parse(text) } catch (e: Exception) { null }) as? Map<*, *> ?: return null
            if (o["lps_discovery"] != 1L) return null
            val port = (o["port"] as? Long)?.takeIf { it in 1..65535 }?.toInt() ?: return null
            val d = LinkedHashMap<String, Any?>()
            for (k in FIELDS) d[k] = cut(o[k]?.toString() ?: "")
            val address = from.hostAddress ?: return null
            d["address"] = address
            d["port"] = port
            d["url"] = if (port == 80) "http://$address/" else "http://$address:$port/"
            return d
        }

        private fun localIPv4(): List<Pair<Inet4Address, InetAddress?>> {
            val list = ArrayList<Pair<Inet4Address, InetAddress?>>()
            try {
                for (ni in NetworkInterface.getNetworkInterfaces() ?: return list) {
                    if (!ni.isUp) continue
                    for (ia in ni.interfaceAddresses) (ia.address as? Inet4Address)?.let { list.add(it to ia.broadcast) }
                }
            } catch (_: Exception) {}
            return list
        }

        /** The broadcast address of each IPv4 network of this device (Wi-Fi, hotspot), and 255.255.255.255. */
        fun broadcastAddresses(): List<InetAddress> {
            val list = ArrayList<InetAddress>()
            for ((a, b) in localIPv4()) if (!a.isLoopbackAddress && b != null && b !in list) list.add(b)
            val all = InetAddress.getByName("255.255.255.255")
            if (all !in list) list.add(all)
            return list
        }

        /**
         * The programs that answer within [waitMs]: devices (address, port, url, product, name, version, platform,
         * device_name, self), this device first, then by name. [targets] null = the broadcast addresses on port 48080.
         */
        fun find(targets: List<InetSocketAddress>?, waitMs: Int, ownPort: Int): List<Map<String, Any?>> {
            val to = targets ?: broadcastAddresses().map { InetSocketAddress(it, PORT) }
            val mine = localIPv4().mapNotNull { it.first.hostAddress }.toSet() + "127.0.0.1"
            val found = LinkedHashMap<String, MutableMap<String, Any?>>()
            DatagramSocket(0).use { s ->
                s.broadcast = true
                fun sendAll() { for (t in to) try { s.send(DatagramPacket(REQUEST.toByteArray(Charsets.US_ASCII), REQUEST.length, t)) } catch (_: Exception) {} }
                val start = System.nanoTime()
                var resent = false
                sendAll()
                val buf = ByteArray(2048)
                while (true) {
                    val now = ((System.nanoTime() - start) / 1_000_000).toInt()
                    if (now >= waitMs) break
                    if (!resent && now >= waitMs / 3) { sendAll(); resent = true }    // in case one was lost
                    s.soTimeout = maxOf(1, (if (resent) waitMs else waitMs / 3) - now)
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (e: SocketTimeoutException) { continue } catch (e: SocketException) { break }
                    val d = parseReply(p.data, p.length, p.address) ?: continue
                    if (!isPrivate(p.address)) continue
                    d["self"] = ownPort > 0 && d["port"] == ownPort && p.address.hostAddress in mine
                    val key = "${d["address"]}:${d["port"]}"
                    if (key !in found) found[key] = d
                }
            }
            return oneSelf(found.values.toList(), if (ownPort > 0) primaryAddress() else null)
                .sortedWith(compareBy<Map<String, Any?>>({ it["self"] != true }, { (it["device_name"] as String).lowercase() }, { it["address"] as String }))
        }

        /** The address this device uses towards other networks (its main network), or null without such a route. A
         *  UDP socket that is only connected sends nothing. */
        fun primaryAddress(): String? = try {
            DatagramSocket().use { s -> s.connect(InetSocketAddress("8.8.8.8", 53)); s.localAddress?.takeIf { !it.isAnyLocalAddress }?.hostAddress }
        } catch (e: Exception) { null }

        /** This device answers once on each of its networks (Wi-Fi, hotspot, 127.0.0.1): only one of those stays in the
         *  list - the address of its main network, else one that is not 127.x or 169.254.x, else the first. */
        fun oneSelf(devices: List<Map<String, Any?>>, primary: String?): List<Map<String, Any?>> {
            val mine = devices.filter { it["self"] == true }
            if (mine.size < 2) return devices
            val keep = mine.firstOrNull { it["address"] == primary }
                ?: mine.firstOrNull { (it["address"] as String).let { a -> !a.startsWith("127.") && !a.startsWith("169.254.") } } ?: mine[0]
            return devices.filter { it["self"] != true || it === keep }
        }
    }
}
