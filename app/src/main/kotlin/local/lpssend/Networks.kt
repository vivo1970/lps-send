package local.lpssend

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The networks of this phone as seen without the location permission (so without the Wi-Fi name): the Wi-Fi
 * address, the hotspot address, and the network that reaches the FTP server.
 */
object Networks {
    class Own(val address: Inet4Address, val prefix: Int, val kind: String) {
        val text: String get() = address.hostAddress ?: ""
    }

    /** All IPv4 addresses of this phone with their kind: "Wi-Fi", "hotspot" or "mobile data and others". */
    fun own(context: Context): List<Own> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifi = HashSet<String>()
        val known = HashSet<String>()
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val lp = cm.getLinkProperties(n) ?: continue
            val isWifi = cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            for (la in lp.linkAddresses) {
                val a = la.address as? Inet4Address ?: continue
                known.add(a.hostAddress ?: continue)
                if (isWifi) wifi.add(a.hostAddress!!)
            }
        }
        val result = ArrayList<Own>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address as? Inet4Address ?: continue
                    val text = a.hostAddress ?: continue
                    val name = ni.name.lowercase()
                    // a hotspot or tethering interface is not one of the phone's own networks (Samsung: swlan0)
                    val kind = when {
                        text in wifi -> "Wi-Fi"
                        text !in known && (name.contains("wlan") || name.startsWith("ap") || name.contains("softap") ||
                            name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("bt-pan")) -> "hotspot"
                        else -> "other"
                    }
                    result.add(Own(a, ia.networkPrefixLength.toInt(), kind))
                }
            }
        } catch (_: Exception) { }
        return result
    }

    /** The own address whose network contains the server address, or null (a name, or not on a network of the phone). */
    fun ownFor(context: Context, cfg: Config): Own? {
        val addr = cfg.addressBytes ?: return null
        return own(context).firstOrNull { Subnet.contains(it.address.address, it.prefix, addr) }
    }

    /**
     * The network whose addresses include the server (the Wi-Fi of the Raspberry Pi, also without Internet: Android
     * would otherwise send to mobile data). Null = default route: a computer on this phone's hotspot, or a name.
     */
    fun serverNetwork(context: Context, cfg: Config): Pair<Network, String>? {
        val addr = cfg.addressBytes ?: return null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val lp = cm.getLinkProperties(n) ?: continue
            for (la in lp.linkAddresses) {
                val own = la.address as? Inet4Address ?: continue
                if (Subnet.contains(own.address, la.prefixLength, addr)) {
                    val caps = cm.getNetworkCapabilities(n)
                    val kind = if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) "Wi-Fi" else (lp.interfaceName ?: "network")
                    val internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                    return n to "$kind ${own.hostAddress}${if (internet) "" else ", no Internet"}"
                }
            }
        }
        return null
    }

    /** [problem]: null = connected and logged in, else what went wrong; [name]: the server's welcome text (may be empty). */
    class TestResult(val problem: String?, val name: String = "")

    /** Connects and logs in as the sending would (same network choice). Not on the UI thread. */
    fun test(context: Context, cfg: Config): TestResult = try {
        FtpClient(serverNetwork(context, cfg)?.first?.socketFactory).use { ftp ->
            ftp.connect(cfg.address, cfg.port, cfg.timeoutSeconds * 1000)
            val name = ftp.greeting.take(40)
            ftp.login(cfg.user, cfg.password)?.let { TestResult("login refused (user or password)", name) } ?: TestResult(null, name)
        }
    } catch (e: IOException) {
        TestResult((e.message ?: e.toString()).trimEnd('.', ' '))
    } catch (e: Exception) {
        TestResult(e.toString())
    }
}
