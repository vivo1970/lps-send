package local.lpssend

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import javax.net.SocketFactory

/** An FTP answer that is not the expected one (the text is the server's own). */
class FtpReplyException(val code: Int, text: String) : IOException(text)

/**
 * Minimal FTP client (plain FTP, passive mode, binary), the one of Live Photo Show Basic plus upload: STOR, MKD.
 * Data connections go to the address of the control connection (as most clients do), so a server behind NAT that
 * announces a wrong address still works.
 *
 * [socketFactory]: the sockets of a chosen network (Android: the Wi-Fi of the server, also without Internet);
 * null = the default route.
 */
class FtpClient(private val socketFactory: SocketFactory? = null) : Closeable {
    @Volatile private var control: Socket? = null
    private lateinit var out: OutputStream
    private lateinit var reader: BufferedReader
    private lateinit var remote: InetAddress
    private var timeoutMs = 15_000

    var mlsd = false
        private set

    /** The text of the server's welcome ("220 ..."), often its name; empty when it says nothing useful. */
    var greeting = ""
        private set

    fun connect(host: String, port: Int, timeoutMs: Int) {
        this.timeoutMs = timeoutMs
        val s = openTcp(InetSocketAddress(host, port), timeoutMs)
        control = s
        remote = s.inetAddress
        out = s.getOutputStream()
        reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        val hello = readReply()
        expect(hello, 2)
        greeting = hello.second.lineSequence().first().drop(4).trim()
    }

    private fun openTcp(address: InetSocketAddress, timeoutMs: Int): Socket {
        if (address.isUnresolved) throw java.net.UnknownHostException(address.hostString)
        val s = socketFactory?.createSocket() ?: Socket()
        try {
            s.connect(address, timeoutMs)
            s.soTimeout = timeoutMs
            return s
        } catch (e: IOException) {
            try { s.close() } catch (_: IOException) { }
            throw e
        }
    }

    /** Returns null after a successful login, else the server's answer to the refused user or password. */
    fun login(user: String, password: String): String? {
        var r = command("USER $user")
        if (r.first == 331 || r.first == 332) r = command("PASS $password")
        if (r.first == 230 || r.first == 202) { afterLogin(); return null }
        if (r.first / 100 == 5) return r.second
        throw FtpReplyException(r.first, r.second)
    }

    private fun afterLogin() {
        command("OPTS UTF8 ON")
        val f = command("FEAT")
        mlsd = f.first == 211 && f.second.uppercase(Locale.ROOT).contains("MLST")
        expect(command("TYPE I"), 2)
    }

    fun disableMlsd() { mlsd = false }   // tests: as with a server without MLSD

    fun changeFolder(path: String): Boolean {
        val r = command("CWD $path")
        if (r.first / 100 == 2) return true
        if (r.first / 100 == 5) return false
        throw FtpReplyException(r.first, r.second)
    }

    /** Lines of a LIST or MLSD answer ("LIST", "MLSD /path"). */
    fun listLines(command: String): List<String> =
        String(transfer(command, 16L * 1024 * 1024), Charsets.UTF_8).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }

    fun download(path: String, maxBytes: Long): ByteArray = transfer("RETR $path", maxBytes)

    /** Goes to [path] ("a/b", relative to the login folder, or "/a/b"), creating the missing folders. */
    fun changeOrMakeFolder(path: String) {
        val clean = path.replace('\\', '/')
        if (clean.isBlank() || changeFolder(clean)) return
        if (clean.startsWith("/")) changeFolder("/")
        for (part in clean.split('/').filter { it.isNotEmpty() }) {
            if (changeFolder(part)) continue
            val r = command("MKD $part")
            if (r.first / 100 != 2 && r.first != 550 && r.first != 521) throw FtpReplyException(r.first, r.second)
            if (!changeFolder(part)) throw FtpReplyException(550, "cannot open or create the folder $part on the server")
        }
    }

    /** Uploads [data] as [name] in the current folder (replaces a file with the same name). */
    fun store(name: String, data: ByteArray) {
        val d = openPassive()
        try {
            val r = command("STOR $name")
            if (r.first != 150 && r.first != 125) throw FtpReplyException(r.first, r.second)
            d.getOutputStream().let { out ->
                out.write(data)
                out.flush()
            }
            d.close()                       // the end of the file for the server
            expect(readReply(), 2)
        } finally {
            try { d.close() } catch (_: IOException) { }
        }
    }

    private fun transfer(command: String, maxBytes: Long): ByteArray {
        val data = openPassive()
        try {
            val r = command(command)
            if (r.first != 150 && r.first != 125) throw FtpReplyException(r.first, r.second)
            val ms = ByteArrayOutputStream()
            data.getInputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    ms.write(buf, 0, n)
                    if (ms.size() > maxBytes) throw IOException("file larger than ${maxBytes / (1024 * 1024)} MB")
                }
            }
            data.close()
            expect(readReply(), 2)
            return ms.toByteArray()
        } finally {
            try { data.close() } catch (_: IOException) { }
        }
    }

    private fun openPassive(): Socket {
        var r = command("PASV")
        var port = -1
        if (r.first == 227) {
            val m = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(r.second)
            if (m != null) port = m.groupValues[5].toInt() * 256 + m.groupValues[6].toInt()
        } else {
            r = command("EPSV")
            val m = Regex("\\|\\|\\|(\\d+)\\|").find(r.second)
            if (r.first == 229 && m != null) port = m.groupValues[1].toInt()
        }
        if (port <= 0 || port > 65535) throw FtpReplyException(r.first, "passive mode refused: ${r.second}")
        return openTcp(InetSocketAddress(remote, port), timeoutMs)
    }

    fun command(line: String): Pair<Int, String> {
        out.write((line + "\r\n").toByteArray(Charsets.UTF_8))
        out.flush()
        return readReply()
    }

    private fun readReply(): Pair<Int, String> {
        val first = reader.readLine() ?: throw IOException("the server closed the connection")
        val code = if (first.length >= 3 && first.substring(0, 3).all { it in '0'..'9' }) first.substring(0, 3).toInt()
                   else throw IOException("not an FTP server (answer: $first)")
        val text = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            val end = first.substring(0, 3) + " "
            while (true) {
                val l = reader.readLine() ?: throw IOException("the server closed the connection")
                text.append('\n').append(l)
                if (l.startsWith(end)) break
            }
        }
        return code to text.toString()
    }

    private fun expect(r: Pair<Int, String>, cls: Int) {
        if (r.first / 100 != cls) throw FtpReplyException(r.first, r.second)
    }

    /** Says QUIT and closes the connection. Only from the thread that uses the client (it writes to the network). */
    override fun close() {
        val c = control ?: return
        control = null
        try { if (c.isConnected && !c.isClosed) c.getOutputStream().write("QUIT\r\n".toByteArray(Charsets.US_ASCII)) } catch (_: Exception) { }
        try { c.close() } catch (_: Exception) { }
    }

    /** Closes the connection without a word; safe from any thread (Android's main thread too). Wakes a waiting thread. */
    fun abort() {
        val c = control ?: return
        control = null
        try { c.close() } catch (_: Exception) { }
    }
}
