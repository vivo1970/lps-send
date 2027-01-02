package local.lpssend

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * Platform-independent checks of Live Photo Show Send, run on the computer by scripts/run-host-checks.ps1:
 * Config, SendLoop ("only the newest photo"), Subnet, FtpClient upload and the connection QR codes (loopback 127.0.0.1 only).
 */
private var checks = 0
private var failed = 0

private fun check(ok: Boolean, name: String) {
    checks++
    if (!ok) { failed++; println("  FAIL: $name") }
}

private fun parse(text: String): Pair<Config, List<String>> {
    val e = ArrayList<String>()
    return Config.parse(text, e) to e
}

private fun configChecks() {
    println("Config")
    val (d, de) = parse(DEFAULT_INI)
    check(de.isEmpty(), "default file has no errors: $de")
    check(d.address == "192.168.50.1" && d.port == 21 && d.user == "camera" && d.password == "camera", "default server: the Raspberry Pi")
    check(d.folder == "" && d.timeoutSeconds == 10, "default folder and timeout")
    check(d.location == "DCIM/Camera" && d.relativePath == "DCIM/Camera/", "default location DCIM/Camera")
    // Android 9: the folder from the file path (no RELATIVE_PATH column)
    val root = "/storage/emulated/0"
    check(Config.relativePathOf("$root/DCIM/Camera/20261228_153012.jpg", root) == "DCIM/Camera/", "Android 9: folder of a photo")
    check(Config.relativePathOf("$root/DCIM/Camera/sub/a.jpg", "$root/") == "DCIM/Camera/sub/", "Android 9: a sub-folder is another folder")
    check(Config.relativePathOf("$root/a.jpg", root) == "", "Android 9: the main folder")
    check(Config.relativePathOf("/storage/1234-ABCD/DCIM/Camera/a.jpg", root) == null, "Android 9: not on the shared storage")
    check(d.extensions == listOf("jpg", "jpeg") && !d.sendNewestAtStart, "default extensions and start")
    val (e0, ee) = parse("")
    check(ee.isEmpty() && e0.address == "192.168.50.1", "empty file = defaults")

    var r = parse("[Server]\naddress = 192.168.001.020\nport = 2121\nuser = me\npassword = a b\nfolder = /live/\n[Photos]\nlocation = /Pictures/Test/\nextensions = .JPG, heic\nsend_newest_at_start = yes\n")
    check(r.second.isEmpty(), "valid settings: ${r.second}")
    check(r.first.address == "192.168.1.20" && r.first.port == 2121 && r.first.user == "me" && r.first.password == "a b", "server values")
    check(r.first.folder == "/live/" && r.first.relativePath == "Pictures/Test/" && r.first.extensions == listOf("jpg", "heic") && r.first.sendNewestAtStart, "photo values")
    check(Config.ipv4(r.first.address)!!.contentEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 20)), "address bytes")
    check(parse("[Server]\naddress = ftp://192.168.1.5/\n").first.address == "192.168.1.5", "ftp:// prefix accepted")
    check(parse("[Server]\naddress = lps.local\n").let { it.second.isEmpty() && it.first.address == "lps.local" && it.first.addressBytes == null }, "name accepted")
    check(parse("[Server]\naddress = 192.168.1.256\n").second.any { it.startsWith("Line 2: [Server] address") }, "bad IPv4 refused")
    check(parse("[Server]\naddress =\n").second.any { it.contains("is empty") }, "empty address refused")
    check(parse("[Server]\naddress = a b\n").second.isNotEmpty(), "address with a space refused")
    check(parse("[Server]\nport = 0\n").second.any { it.contains("between 1 and 65535") }, "port range")
    check(parse("[Server]\nuser = a b\n").second.any { it.contains("one word") }, "user with spaces refused")
    check(parse("[Server]\nfolder = ../x\n").second.isNotEmpty(), "folder with .. refused")
    check(parse("[Server]\ntimeout_seconds = 1\n").second.isNotEmpty(), "timeout range")
    check(parse("[Photos]\nlocation =\n").first.location == "DCIM/Camera", "empty location = DCIM/Camera")
    check(parse("[Photos]\nlocation = ftp://x/y\n").second.isNotEmpty(), "ftp:// location refused")
    check(parse("[Photos]\nextensions = ,\n").second.any { it.contains("is empty") }, "empty extensions refused")
    check(parse("[Photos]\nsend_newest_at_start = maybe\n").second.any { it.contains("true or false") }, "bool checked")
    check(parse("[Photos]\nlocaton = DCIM\n").second.any { it.contains("did you mean location") }, "unknown setting with suggestion")
    check(parse("[Sever]\n").second.any { it.contains("unknown section [Sever]") }, "unknown section")
}

private class FakeLibrary : PhotoLibrary {
    val photos = ArrayList<Photo>()
    val data = HashMap<Long, ByteArray>()
    var failRead = false
    fun add(id: Long, name: String, bytes: ByteArray = jpeg(id.toInt())) { photos.add(Photo(id, name, bytes.size.toLong())); data[id] = bytes }
    override fun newest(): Photo? = photos.maxByOrNull { it.id }
    override fun read(p: Photo): ByteArray { if (failRead) throw java.io.IOException("read error"); return data[p.id]!! }
}

private fun jpeg(n: Int) = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), n.toByte(), 0xFF.toByte(), 0xD9.toByte())

private fun loopChecks() {
    println("SendLoop")
    val lib = FakeLibrary()
    val sent = ArrayList<String>()
    var fail = false
    val loop = SendLoop(lib, { name, _ -> if (fail) throw java.io.IOException("connection refused"); sent.add(name) })
    lib.add(1, "old.jpg")
    loop.start(sendNewest = false)
    check(loop.step() is StepResult.Idle && sent.isEmpty(), "photos already there are not sent")
    lib.add(2, "a.jpg")
    check(loop.step().let { it is StepResult.Sent && it.photo.name == "a.jpg" } && sent == listOf("a.jpg"), "new photo sent")
    check(loop.step() is StepResult.Idle, "sent once only")
    lib.add(3, "b.jpg"); lib.add(4, "c.jpg"); lib.add(5, "d.jpg")
    loop.step()
    check(sent == listOf("a.jpg", "d.jpg") && loop.step() is StepResult.Idle, "burst: only the newest is sent")
    fail = true
    lib.add(6, "e.jpg")
    check(loop.step().let { it is StepResult.Failed && it.photo.name == "e.jpg" }, "server down: failed")
    lib.add(7, "f.jpg")
    fail = false
    check(loop.step().let { it is StepResult.Sent && it.photo.name == "f.jpg" } && "e.jpg" !in sent, "after the failure the newest is sent, the older skipped")
    check(loop.step(force = true).let { it is StepResult.Sent && it.photo.name == "f.jpg" }, "send now: the newest again")
    lib.add(8, "g.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte()).plus(ByteArray(10)))
    lib.photos[lib.photos.size - 1] = Photo(8, "g.jpg", 100)       // library says 100 bytes, 12 read: still written
    check(loop.step() is StepResult.NotReady, "photo still being written: not ready")
    lib.photos[lib.photos.size - 1] = Photo(8, "g.jpg", 12)
    check(loop.step() is StepResult.Sent, "then sent")
    lib.add(9, "h.jpg", ByteArray(20))
    check(loop.step() is StepResult.NotReady, "a .jpg that is not a JPEG is not sent")
    lib.failRead = true
    lib.add(10, "i.jpg")
    check(loop.step() is StepResult.Failed, "read error reported")

    val lib2 = FakeLibrary()
    lib2.add(1, "x.jpg")
    val sent2 = ArrayList<String>()
    val loop2 = SendLoop(lib2, { name, _ -> sent2.add(name) })
    loop2.start(sendNewest = true)
    check(loop2.step() is StepResult.Sent && sent2 == listOf("x.jpg"), "send_newest_at_start sends the newest")
    val empty = SendLoop(FakeLibrary(), { _, _ -> })
    empty.start(false)
    check(empty.step() is StepResult.Idle && empty.lastSentId == -1L, "empty folder")

    check(SendLoop.hasExtension("A.JPG", listOf("jpg")) && !SendLoop.hasExtension("a.heic", listOf("jpg")) && !SendLoop.hasExtension(".jpg", listOf("jpg")), "extensions")
    check(SendLoop.complete(Photo(1, "a.heic", 3), byteArrayOf(1, 2, 3)), "HEIC: size only")
    check(!SendLoop.complete(Photo(1, "a.jpg", 0), ByteArray(0)), "empty file not complete")
}

private fun subnetChecks() {
    println("Subnet")
    fun ip(s: String) = Config.ipv4(s)!!
    check(Subnet.contains(ip("192.168.50.23"), 24, ip("192.168.50.1")), "same /24")
    check(!Subnet.contains(ip("192.168.1.23"), 24, ip("192.168.50.1")), "other /24")
    check(Subnet.contains(ip("10.1.2.3"), 8, ip("10.200.0.1")), "/8")
    check(Subnet.contains(ip("172.20.10.2"), 28, ip("172.20.10.14")) && !Subnet.contains(ip("172.20.10.2"), 28, ip("172.20.10.17")), "/28")
    check(Subnet.contains(ip("192.168.50.5"), 23, ip("192.168.51.1")), "/23")
    check(!Subnet.contains(ip("192.168.50.5"), 0, ip("8.8.8.8")), "default route is not the server's network")
    check(Subnet.contains(ip("192.168.50.5"), 32, ip("192.168.50.5")) && !Subnet.contains(ip("192.168.50.5"), 32, ip("192.168.50.6")), "/32")
}

/** A tiny FTP server for the upload check: one user, PASV, STOR, CWD, MKD. Files are kept in memory. */
private class TestFtpServer(val user: String, val password: String) {
    val files = ConcurrentHashMap<String, ByteArray>()
    val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port get() = server.localPort
    @Volatile var log = StringBuilder()

    init { Thread { try { while (true) { val s = server.accept(); Thread { session(s) }.start() } } catch (_: Exception) { } }.apply { isDaemon = true }.start() }

    private fun session(s: Socket) = s.use {
        val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        val w = s.getOutputStream()
        fun reply(t: String) { w.write((t + "\r\n").toByteArray()); w.flush() }
        var cwd = "/"
        var pasv: ServerSocket? = null
        var given = ""
        var logged = false
        fun path(a: String) = (if (a.startsWith("/")) a else cwd.trimEnd('/') + "/" + a).replace(Regex("/+"), "/").let { if (it.length > 1) it.trimEnd('/') else it }
        reply("220 test")
        while (true) {
            val line = r.readLine() ?: break
            val cmd = line.substringBefore(' ').uppercase()
            val arg = line.substringAfter(' ', "")
            synchronized(this) { log.append(cmd).append(' ') }
            if (!logged && cmd != "USER" && cmd != "PASS" && cmd != "QUIT") { reply("530 login first"); continue }
            when (cmd) {
                "USER" -> { given = arg; reply("331 password") }
                "PASS" -> if (given == user && arg == password) { logged = true; reply("230 ok") } else reply("530 wrong")
                "OPTS", "TYPE" -> reply("200 ok")
                "FEAT" -> reply("211 end")
                "CWD" -> { val p = path(arg); if (p in folders) { cwd = p; reply("250 ok") } else reply("550 no") }
                "MKD" -> { folders.add(path(arg)); reply("257 made") }
                "PASV" -> {
                    pasv = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
                    val p = pasv.localPort
                    reply("227 Entering Passive Mode (127,0,0,1,${p / 256},${p % 256})")
                }
                "STOR" -> {
                    val ps = pasv ?: run { reply("425 no pasv"); null }
                    if (ps != null) {
                        reply("150 go")
                        val d = ps.accept()
                        val ms = ByteArrayOutputStream()
                        d.getInputStream().use { it.copyTo(ms) }
                        d.close(); ps.close(); pasv = null
                        files[path(arg)] = ms.toByteArray()
                        reply("226 done")
                    }
                }
                "QUIT" -> { reply("221 bye"); break }
                else -> reply("502 no")
            }
        }
    }

    fun close() = server.close()
}

private fun ftpChecks() {
    println("FtpClient upload")
    val srv = TestFtpServer("camera", "camera")
    try {
        val photo = ByteArray(3_000_000) { (it * 31).toByte() }
        FtpClient().use { f ->
            f.connect("127.0.0.1", srv.port, 5000)
            check(f.login("camera", "camera") == null, "login")
            f.store("IMG_1.jpg", photo)
        }
        check(srv.files["/IMG_1.jpg"]?.contentEquals(photo) == true, "3 MB photo uploaded intact")
        FtpClient(javax.net.SocketFactory.getDefault()).use { f ->
            f.connect("127.0.0.1", srv.port, 5000)
            f.login("camera", "camera")
            f.changeOrMakeFolder("live/day1")
            f.store("IMG_2.jpg", byteArrayOf(1, 2, 3))
        }
        check(srv.files["/live/day1/IMG_2.jpg"]?.contentEquals(byteArrayOf(1, 2, 3)) == true, "missing folders created (with a socket factory)")
        FtpClient().use { f ->
            f.connect("127.0.0.1", srv.port, 5000)
            check(f.login("camera", "wrong") != null, "wrong password: refused")
        }
        val lib = FakeLibrary()
        lib.add(1, "old.jpg");
        val loop = SendLoop(lib, { name, data ->
            FtpClient().use { f -> f.connect("127.0.0.1", srv.port, 5000); f.login("camera", "camera")?.let { throw java.io.IOException(it) }; f.store(name, data) }
        })
        loop.start(false)
        lib.add(2, "new.jpg")
        check(loop.step() is StepResult.Sent && srv.files["/new.jpg"]?.contentEquals(jpeg(2)) == true && srv.files["/old.jpg"] == null, "SendLoop over FTP: only the new photo")
    } finally {
        srv.close()
    }
    val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }   // closed: nobody listens
    val lib = FakeLibrary()
    val loop = SendLoop(lib, { name, data -> FtpClient().use { f -> f.connect("127.0.0.1", port, 2000); f.store(name, data) } })
    loop.start(false)
    lib.add(1, "a.jpg")
    check(loop.step() is StepResult.Failed, "server not running: failed, tried again later")
}

private fun connectChecks() {
    println("Connection QR codes")
    var q = QrInfo.parse("WIFI:T:WPA;S:LPS-Basic;P:pass\\;word;;")
    check(q == QrInfo.Wifi("LPS-Basic", "pass;word", "WPA", false), "Wi-Fi QR code of Live Photo Show Basic: $q")
    q = QrInfo.parse("WIFI:S:a\\:b\\,c\\\\d\\\"e;P:12345678;T:WPA;H:true;;")
    check(q == QrInfo.Wifi("a:b,c\\d\"e", "12345678", "WPA", true), "escapes, any order, hidden: $q")
    check(QrInfo.parse("WIFI:T:nopass;S:Open;;") == QrInfo.Wifi("Open", "", "nopass", false), "open network")
    check((QrInfo.parse("wifi:T:SAE;S:x;P:12345678;;") as? QrInfo.Wifi)?.security == "SAE", "WPA3")
    check((QrInfo.parse("WIFI:T:WEP;S:x;P:abc;;") as? QrInfo.Wifi)?.security == "WEP", "WEP reported as such")
    check(QrInfo.parse("WIFI:T:WPA;P:x;;") is QrInfo.Other, "Wi-Fi QR code without a name: not usable")
    q = QrInfo.parse("ftp://camera:camera@192.168.50.1/")
    check(q == QrInfo.Server("192.168.50.1", 21, "camera", "camera", ""), "LPS Send QR code: $q")
    q = QrInfo.parse("FTP://LPS:a%40b%3A%20c%C3%A8@192.168.43.10:2121/live/")
    check(q == QrInfo.Server("192.168.43.10", 2121, "LPS", "a@b: cè", "live"), "port, folder and percent-encoding: $q")
    check(QrInfo.parse("ftp://192.168.1.2") == QrInfo.Server("192.168.1.2", 21, "anonymous", "", ""), "no user: anonymous")
    check(QrInfo.parse("ftp://a:b%4@1.2.3.4/") is QrInfo.Other, "broken escape refused")
    check(QrInfo.parse("ftp://a:b@1.2.3.4:99999/") is QrInfo.Other, "bad port refused")
    check(QrInfo.parse("ftp://a:b%0A@1.2.3.4/") is QrInfo.Other, "line break refused")
    check(QrInfo.parse("http://192.168.50.1:81") is QrInfo.Settings, "Settings QR code recognized")
    check(QrInfo.parse("hello") is QrInfo.Other, "other text")

    val a = QrInfo.Server("192.168.50.1", 21, "camera", "camera", "")
    val b = QrInfo.Server("192.168.1.206", 21, "camera", "camera", "")
    val home = byteArrayOf(192.toByte(), 168.toByte(), 1, 50) to 24
    check(Connect.chooseServer(listOf(a, b), listOf(home)) == b, "the address on a network of the phone is chosen")
    check(Connect.chooseServer(listOf(a, b), emptyList()) == a, "else the first")
    check(Connect.chooseServer(emptyList(), listOf(home)) == null, "none")
    check(Connect.chooseServer(listOf(a, b), listOf(home), joiningWifi = true) == a, "joining the Wi-Fi of the QR code: the first")

    val s = QrInfo.Server("192.168.43.10", 2121, "LPS", " a\"b ", "live")
    val t = Connect.applyServer(DEFAULT_INI, s)
    val (c, e) = parse(t)
    check(e.isEmpty(), "applied settings have no errors: $e")
    check(c.address == "192.168.43.10" && c.port == 2121 && c.user == "LPS" && c.password == " a\"b " && c.folder == "live", "applied values")
    check(c.location == "DCIM/Camera" && c.extensions == listOf("jpg", "jpeg"), "other settings kept")
    check(t.lines().size == DEFAULT_INI.lines().size && t.lines().filter { it.startsWith(";") } == DEFAULT_INI.lines().filter { it.startsWith(";") }, "comments kept, no line added")
    check(parse(Connect.applyServer(t, a)).first.let { it.folder == "" && it.password == "camera" && it.port == 21 }, "applied again")
    check(Connect.setValue("[Server]\n; address = x\nport = 21\n\n[Photos]\nlocation = DCIM/Camera\n", "Server", "address", "1.2.3.4") ==
        "[Server]\n; address = x\nport = 21\naddress = 1.2.3.4\n\n[Photos]\nlocation = DCIM/Camera\n", "missing key added at the end of its section")
    check(Connect.setValue("[Photos]\nlocation = x\n", "Server", "user", "u") == "[Photos]\nlocation = x\n\n[Server]\nuser = u\n", "missing section added")
    check(Connect.setValue("[server]\r\nUSER = a\r\n", "Server", "user", "b") == "[server]\r\nuser = b\r\n", "any case, CR LF kept")
    check(Connect.setValue("[Server]\nfolder = x\n", "Server", "folder", "") == "[Server]\nfolder =\n", "empty value")
}

/**
 * The schema (assets/settings-schema.json) and the parser agree: the same settings and defaults, every range,
 * option and rule of the schema gives the expected problem on its own setting, and every setting has a hint.
 */
fun schemaChecks(root: String) {
    println("Settings schema")
    val schema = Schema.load(java.io.File(root, "app/src/main/assets/settings-schema.json").readText())
    check(schema.product == "lps-send" && schema.version == 1 && schema.file == Config.FILE_NAME, "schema identity")

    // the same settings, in the same order, with the same defaults as the default file
    val defaults = LinkedHashMap<String, String>()
    var sec = ""
    for (line in DEFAULT_INI.lines()) {
        Regex("^\\[(.+)]$").find(line.trim())?.let { sec = it.groupValues[1] }
        Regex("^([a-z_]+) =(.*)$").find(line)?.let { defaults["$sec.${it.groupValues[1]}"] = it.groupValues[2].trim() }
    }
    check(schema.settings.map { it.id } == defaults.keys.toList(), "schema settings = default file settings: ${schema.settings.map { it.id }} / ${defaults.keys}")
    for (st in schema.settings) check(st.default == defaults[st.id], "default of ${st.id}: '${st.default}' / '${defaults[st.id]}'")
    check(Config.check(DEFAULT_INI).second.isEmpty(), "default file: no problem")
    check(schema.settings.all { it.label.isNotEmpty() && it.help.isNotEmpty() && it.hint.isNotEmpty() }, "every setting has label, help and hint")
    check(schema.settings.all { it.level == "basic" || it.level == "advanced" }, "levels")

    fun problems(id: String, value: String): List<Problem> {
        val (s, k) = id.split('.', limit = 2)
        return Config.check(Connect.setValue(DEFAULT_INI, s, k, value)).second
    }
    fun errorOn(id: String, value: String, code: String? = null): Boolean {
        val all = problems(id, value)
        return all.isNotEmpty() && all.all { "${it.section}.${it.key}" == id } &&
            all.any { it.isError && (code == null || it.code == code) }
    }
    fun noErrorOn(id: String, value: String) = problems(id, value).none { it.isError }

    for (st in schema.settings) {
        val id = st.id
        when (st.type) {
            "int" -> {
                check(errorOn(id, "${st.min!! - 1}", "range") && errorOn(id, "${st.max!! + 1}", "range"), "$id outside ${st.min} - ${st.max}: error")
                check(noErrorOn(id, "${st.min}") && noErrorOn(id, "${st.max}"), "$id at ${st.min} and ${st.max}: no error")
                check(errorOn(id, "abc", "number"), "$id not a number: error")
            }
            "port" -> {
                check(errorOn(id, "0", "range") && errorOn(id, "65536", "range") && noErrorOn(id, "1") && noErrorOn(id, "65535"), "$id port range")
                check(errorOn(id, "abc", "number"), "$id not a number: error")
            }
            "bool" -> {
                // a rule may need another setting too: only this setting's own errors
                fun ownOk(v: String) = problems(id, v).none { it.isError && "${it.section}.${it.key}" == id }
                check(errorOn(id, "maybe", "bool") && ownOk("true") && ownOk("false"), "$id true / false")
            }
            "multichoice" -> {
                for (o in st.options) check(noErrorOn(id, o.value), "$id option ${o.value}: no error")
                check(errorOn(id, "png", "invalid"), "$id unknown option: error")
                if (st.minCount > 0) check(errorOn(id, "", "empty"), "$id empty: error")
            }
            "host" -> check(errorOn(id, "a b") && errorOn(id, "300.1.1.1") && noErrorOn(id, "192.168.1.20") && noErrorOn(id, "nas.local"), "$id host")
            "text" -> {
                if (st.patternHelp.isNotEmpty()) check(errorOn(id, "a b", "spaces"), "$id pattern: error")
                if (st.maxLen > 0) check(errorOn(id, "x".repeat(st.maxLen + 1)) && noErrorOn(id, "x".repeat(st.maxLen)), "$id max length")
            }
            "password" -> {
                if (st.minLen > 0) check(errorOn(id, "x".repeat(st.minLen - 1), "short") && noErrorOn(id, "x".repeat(st.minLen)), "$id min length")
                if (st.maxLen > 0) check(errorOn(id, "x".repeat(st.maxLen + 1)), "$id max length")
            }
            "path" -> check(errorOn(id, "../x", "invalid") && noErrorOn(id, st.examples.lastOrNull() ?: "a/b"), "$id path")
        }
        if (!st.allowEmpty) check(errorOn(id, ""), "$id empty: error")
        else check(noErrorOn(id, ""), "$id empty: allowed")
    }

    // rules: each id is the code of its problem, on its fields
    for (r in schema.rules) check(r.message.isNotEmpty() && r.fields.all { f -> schema.settings.any { it.id == f } }, "rule ${r.id}: message and fields")
    val heic = problems("Photos.extensions", "jpg, heic")
    check(heic.size == 1 && heic[0].code == "heic-not-on-pi" && heic[0].level == Problem.WARNING &&
        heic[0].message == schema.rules.first { it.id == "heic-not-on-pi" }.message, "HEIC: the warning of the rule, saving allowed")
    check(problems("Photos.extensions", "jpg").isEmpty(), "JPEG only: no warning")
    // [Web] (setValue writes outer spaces in quotes): on the network from the start, with the password livephotoshow (also when empty), as Live Photo Show Basic
    val d0 = Config.parse(DEFAULT_INI, ArrayList())
    check(d0.webEnabled && d0.webPassword == "livephotoshow" && d0.webDefaultPassword, "default: page on the network, password livephotoshow")
    check(Config().webEnabled && Config().webPassword == "livephotoshow", "without a [Web] section: the same")
    val emptyPw = Config.check(Connect.setValue(DEFAULT_INI, "Web", "password", ""))
    check(emptyPw.second.isEmpty() && emptyPw.first.webPassword == "livephotoshow", "empty page password = livephotoshow, no problem")
    val ownPw = Config.check(Connect.setValue(DEFAULT_INI, "Web", "password", "abcd")).first
    check(ownPw.webPassword == "abcd" && !ownPw.webDefaultPassword, "own page password")
    for (w in listOf("pàss wörd", "a;b#c=d:e", " spaced ", "日本語\uD83D\uDE00", "x".repeat(60) + "\uD83D\uDE00".repeat(4))) {
        val r = Config.check(Connect.setValue(DEFAULT_INI, "Web", "password", w))
        check(r.second.isEmpty() && r.first.webPassword == w, "page password of any kind: $w")
    }
    check(Config.check(Connect.setValue(DEFAULT_INI, "Web", "password", "abc")).second.map { it.code } == listOf("short"), "short password: only that error")
    check(Config.check(Connect.setValue(DEFAULT_INI, "Web", "password", "x".repeat(65))).second.map { it.code } == listOf("long"), "long password")
    check(Config.check("[Web]\npassword = ab\tcd\n").second.map { it.code } == listOf("invalid"), "control character in the password")
    check(Config.webPasswordProblem("abc") == "must be 4 to 64 characters." && Config.webPasswordProblem("abcd").isEmpty(), "the same text as Live Photo Show Basic")

    // problems of the file itself are attached to no setting; the old text form is unchanged
    val bad = Config.check(DEFAULT_INI + "\n[Photos]\nsize = 3\n").second
    check(bad.isNotEmpty() && bad.all { it.section == null && it.isError }, "file problems: no setting")
    val errs = ArrayList<String>()
    Config.parse(Connect.setValue(DEFAULT_INI, "Server", "port", "0"), errs)
    check(errs.size == 1 && Regex("^Line \\d+: \\[Server] port = 0 must be between 1 and 65535\\.$").matches(errs[0]), "text form of an error: $errs")
    check(schema.setting("Server", "port")!!.hint == "Write a port number from 1 to 65535. Examples: 21, 2121.", "port hint")
    check(schema.setting("Server", "timeout_seconds")!!.hint == "Write a whole number from 2 to 120 seconds.", "range hint")

    // JSON
    val j = Json.parse("{\"a\":[1,2.5,\"x\\n\\u00e8\",true,null],\"b\":{}}") as Map<*, *>
    check(j["a"] == listOf(1L, 2.5, "x\n\u00e8", true, null) && j["b"] == emptyMap<String, Any?>(), "JSON read")
    check(Json.write(j) == "{\"a\":[1,2.5,\"x\\n\u00e8\",true,null],\"b\":{}}", "JSON write: ${Json.write(j)}")
    check(Json.write("<script>") == "\"\\u003cscript\\u003e\"", "JSON write escapes < >")
    check(runCatching { Json.parse("{\"a\":1,}") }.isFailure && runCatching { Json.parse("[1] 2") }.isFailure, "bad JSON refused")
}

/** The settings API and its HTTP server: values, checks, saving, conflicts, expert mode, who may ask. */
fun apiChecks(root: String) {
    println("Settings API and page server")
    val schemaJson = java.io.File(root, "app/src/main/assets/settings-schema.json").readText()
    var file = DEFAULT_INI
    var saved: Pair<Config, Config>? = null
    val store = object : SettingsApi.Store {
        override fun read() = file
        override fun write(text: String) { file = text }
    }
    val api = SettingsApi(schemaJson, store, info = { mapOf("name" to "Live Photo Show Send", "device_name" to "Test") }, onSaved = { a, b -> saved = a to b })
    fun call(m: String, path: String, body: Any? = null): Pair<Int, Map<*, *>> {
        val r = api.handle(m, path, if (body == null) "" else Json.write(body))
        return r.code to (Json.parse(r.body) as Map<*, *>)
    }
    fun errs(r: Map<*, *>) = (r["errors"] as List<*>).map { it as Map<*, *> }
    fun warns(r: Map<*, *>) = (r["warnings"] as List<*>).map { it as Map<*, *> }

    val (c0, v0) = call("GET", "/api/values")
    val values = v0["values"] as Map<*, *>
    val rev = v0["revision"] as String
    check(c0 == 200 && values.size == 13 && values["Server.port"] == "21" && values["Web.enabled"] == "true" && values["Web.password"] == "livephotoshow" && rev.length == 24, "values: $values")
    check(errs(v0).isEmpty() && warns(v0).isEmpty(), "values: no problem")
    check(call("GET", "/api/schema").first == 200 && call("GET", "/api/info").second["device_name"] == "Test", "schema and info")

    val (c1, r1) = call("POST", "/api/validate", mapOf("changes" to mapOf("Server.port" to "0")))
    check(c1 == 200 && errs(r1).size == 1 && errs(r1)[0]["field"] == "Server.port" && errs(r1)[0]["code"] == "range" &&
        (errs(r1)[0]["hint"] as String).contains("65535"), "validate: the error on its field with the hint: $r1")
    val r2 = call("POST", "/api/validate", mapOf("changes" to mapOf("Web.password" to ""))).second
    check(errs(r2).isEmpty() && warns(r2).isEmpty(), "validate: an empty page password is livephotoshow, no problem")
    check(warns(call("POST", "/api/validate", mapOf("changes" to mapOf("Photos.extensions" to "jpg, heic"))).second).size == 1, "validate: a warning")
    check(call("POST", "/api/validate", mapOf("changes" to mapOf("Server.nope" to "1"))).first == 400, "unknown setting: refused")
    check(call("POST", "/api/validate", mapOf("changes" to mapOf("Server.user" to "a\nb"))).first == 400, "value on two lines: refused")
    check(call("POST", "/api/validate", "x").first == 400 && api.handle("POST", "/api/validate", "{").code == 400, "bad bodies refused")
    check(file == DEFAULT_INI, "validate writes nothing")

    check(call("POST", "/api/save", mapOf("revision" to "old", "changes" to mapOf("Server.port" to "2121"))).first == 409 && file == DEFAULT_INI, "old revision: conflict, nothing written")
    val (c3, r3) = call("POST", "/api/save", mapOf("revision" to rev, "changes" to mapOf("Server.port" to "70000")))
    check(c3 == 422 && errs(r3).isNotEmpty() && file == DEFAULT_INI, "error: not saved")
    val (c4, r4) = call("POST", "/api/save", mapOf("revision" to rev, "changes" to mapOf("Server.port" to "2121", "Device.name" to "Camera 1")))
    check(c4 == 200 && (r4["values"] as Map<*, *>)["Server.port"] == "2121" && r4["revision"] != rev, "saved")
    check(file.contains("\nport = 2121\n") && file.contains("\nname = Camera 1\n") && file.lines().size == DEFAULT_INI.lines().size &&
        file.lines().filter { it.startsWith(";") } == DEFAULT_INI.lines().filter { it.startsWith(";") }, "saved into the file, comments kept")
    check(saved.let { it != null && it.first.port == 21 && it.second.port == 2121 }, "onSaved: before and after")
    check(call("POST", "/api/save", mapOf("revision" to rev, "changes" to mapOf("Server.port" to "21"))).first == 409, "a second computer with the old revision: conflict")

    val rev2 = r4["revision"] as String
    val (c5, r5) = call("POST", "/api/check", mapOf("text" to "[Server]\nport = x\n"))
    check(c5 == 200 && errs(r5).size == 1 && (errs(r5)[0]["text"] as String).startsWith("Line 2: [Server] port"), "expert mode: check")
    check(call("POST", "/api/save-text", mapOf("revision" to rev2, "text" to "[Server]\nport = x\n")).first == 422, "expert mode: an error is not saved")
    val t = call("GET", "/api/text").second
    check(t["text"] == file && t["revision"] == rev2, "expert mode: the text")
    check(call("POST", "/api/save-text", mapOf("revision" to rev2, "text" to file.replace("port = 2121", "port = 2122"))).first == 200 && file.contains("port = 2122"), "expert mode: saved")

    file = Connect.setValue(Connect.setValue(file, "Web", "enabled", "true"), "Web", "password", "secret1")
    val d = call("GET", "/api/defaults").second
    val dv = d["values"] as Map<*, *>
    check(dv["Server.port"] == "21" && dv["Web.password"] == "secret1" && dv["Web.enabled"] == "true" && dv["Device.name"] == "Camera 1", "defaults keep the page settings and the name")
    check(Config.check(d["text"] as String).second.isEmpty(), "defaults text: no problem")

    // Export / Import: the file to download, and copies kept in the app's folder
    check((call("GET", "/api/info").second["features"] as List<*>).isEmpty() && call("POST", "/api/export").first == 404 &&
        call("GET", "/api/exports").first == 404, "no copies without a folder")
    val dir = java.nio.file.Files.createTempDirectory("lps-send-exports").toFile()
    try {
        val api2 = SettingsApi(schemaJson, store, info = { mapOf("device_name" to "Galaxy A50") }, onSaved = { _, _ -> },
            exportFolder = { java.io.File(dir, "copies") })
        fun call2(m: String, path: String): Pair<Int, Map<*, *>> = api2.handle(m, path, "").let { it.code to (Json.parse(it.body) as Map<*, *>) }
        check(call2("GET", "/api/info").second["features"] == listOf("export", "import"), "features: export and import")
        val dl = api2.handle("GET", "/api/download", "")
        check(dl.code == 200 && dl.body == file && dl.type == "application/octet-stream" &&
            Regex("attachment; filename=\"lps-send-Galaxy-A50-\\d{8}-\\d{6}\\.ini\"").matches(dl.headers["Content-Disposition"] ?: ""), "download: ${dl.headers}")
        check(SettingsApi.exportFileName("  Phone / 1 ", java.util.Date(0)).matches(Regex("lps-send-Phone-1-19700101-\\d{6}\\.ini")) &&
            SettingsApi.exportFileName("???", java.util.Date(0)).startsWith("lps-send-device-"), "export file name")
        val (e1, x1) = call2("POST", "/api/export")
        val (_, x2) = call2("POST", "/api/export")
        check(e1 == 200 && (x1["name"] as String).startsWith("lps-send-Galaxy-A50-") && x1["name"] != x2["name"], "export: two copies: $x1 $x2")
        val list = (call2("GET", "/api/exports").second["files"] as List<*>).map { (it as Map<*, *>)["name"] }
        check(list.size == 2 && list.containsAll(listOf(x1["name"], x2["name"])), "exports: listed")
        check(call2("GET", "/api/exports/" + x1["name"]).second["text"] == file, "exports: a copy read back")
        check(call2("GET", "/api/exports/..%2Fsecret.ini").first == 404 && call2("GET", "/api/exports/other.ini").first == 404, "exports: only copies of the folder")
        fun del(n: Any?) = api2.handle("POST", "/api/delete-export", Json.write(mapOf("name" to n))).code
        check(del("lps-send.ini") == 404 && del("../lps-send-a.ini") == 404 && del(5) == 400, "delete: only copies of the folder")
        check(del(x1["name"]) == 200 && (call2("GET", "/api/exports").second["files"] as List<*>).map { (it as Map<*, *>)["name"] } == listOf(x2["name"]) &&
            del(x1["name"]) == 404, "delete: one copy deleted, the other kept")
        check(call2("GET", "/api/devices").first == 404, "no devices list without Discovery")
        val api3 = SettingsApi(schemaJson, store, info = { mapOf("device_name" to "A") }, onSaved = { _, _ -> },
            devices = { listOf(mapOf("device_name" to "Stage left")) })
        check((Json.parse(api3.handle("GET", "/api/info", "").body) as Map<*, *>)["features"] == listOf("devices", "copy") &&
            api3.handle("GET", "/api/devices", "").body == "{\"devices\":[{\"device_name\":\"Stage left\"}]}", "devices list")
    } finally { dir.deleteRecursively() }
    copyChecks(schemaJson)

    // who may ask
    val page = "<html>form</html>".toByteArray()
    var access = SettingsHttp.Access(false, "")
    val http = SettingsHttp(api::reply, page, mapOf("/logo.png" to ("image/png" to byteArrayOf(1, 2, 3))), "tok123") { access }
    val lo = java.net.InetAddress.getByName("127.0.0.1")
    val lan = java.net.InetAddress.getByName("192.168.50.23")
    val wan = java.net.InetAddress.getByName("8.8.8.8")
    val json = mapOf("content-type" to "application/json", "x-lps" to "1")
    fun ask(m: String, path: String, h: Map<String, String> = emptyMap(), from: java.net.InetAddress = lo, body: String = "") =
        http.respond(SettingsHttp.Request(m, path, h, body, from))
    check(ask("GET", "/").code == 200 && String(ask("GET", "/").body) == "<html>form</html>", "inside the phone: the page")
    check(ask("GET", "/api/info").code == 403, "inside the phone without the token: refused")
    check(ask("GET", "/api/info", mapOf("x-lps-token" to "tok12")).code == 403, "wrong token: refused")
    check(ask("GET", "/api/info", mapOf("x-lps-token" to "tok123")).code == 200, "with the token: allowed")
    check(ask("POST", "/api/validate", mapOf("x-lps-token" to "tok123"), body = "{\"changes\":{}}").code == 403, "POST without X-LPS: refused")
    check(ask("POST", "/api/validate", mapOf("x-lps-token" to "tok123", "x-lps" to "1", "content-type" to "text/plain"), body = "{\"changes\":{}}").code == 403, "POST not JSON: refused")
    check(ask("POST", "/api/validate", mapOf("x-lps-token" to "tok123") + json, body = "{\"changes\":{}}").code == 200, "POST from the page: allowed")
    check(ask("GET", "/other").code == 404 && ask("DELETE", "/api/info").code == 405, "other paths and methods")
    check(ask("GET", "/logo.png", from = lan).code == 200 && ask("GET", "/logo.png", from = wan).code == 403 &&
        ask("POST", "/logo.png", from = lan).code == 405, "the logo: public on the local network only")
    check(ask("POST", "/api/export", mapOf("x-lps-token" to "tok123", "x-lps" to "1")).code == 404, "POST without a body needs no JSON type")
    check(ask("GET", "/", from = lan).code == 403, "network, page not allowed: refused")
    access = SettingsHttp.Access(true, "secret1")
    val r401 = ask("GET", "/", from = lan)
    check(r401.code == 401 && r401.headers["WWW-Authenticate"]?.startsWith("Basic") == true, "network: the password is asked")
    fun basic(u: String, p: String) = mapOf("authorization" to "Basic " + java.util.Base64.getEncoder().encodeToString("$u:$p".toByteArray()))
    check(ask("GET", "/api/info", basic("x", "wrong"), lan).code == 401, "network: wrong password refused")
    check(ask("GET", "/api/info", basic("any", "secret1"), lan).code == 200 && ask("GET", "/", basic("", "secret1"), lan).code == 200, "network: right password, any user")
    check(ask("GET", "/api/info", basic("any", "secret1") + mapOf("x-lps-token" to "tok123"), wan).code == 403, "public address: refused")
    check(ask("POST", "/api/validate", basic("a", "secret1"), lan, "{\"changes\":{}}").code == 403, "network POST without X-LPS: refused")
    check(SettingsHttp.isPrivate(java.net.InetAddress.getByName("10.1.2.3")) && SettingsHttp.isPrivate(java.net.InetAddress.getByName("172.20.0.1")) &&
        !SettingsHttp.isPrivate(java.net.InetAddress.getByName("172.32.0.1")) && SettingsHttp.isPrivate(java.net.InetAddress.getByName("fd00::1")), "private addresses")

    // real sockets
    val port = http.startLocal()
    fun raw(port: Int, request: String): String = java.net.Socket("127.0.0.1", port).use { s ->
        s.soTimeout = 5000
        s.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
        s.getInputStream().readBytes().toString(Charsets.UTF_8)
    }
    val got = raw(port, "GET /api/info HTTP/1.1\r\nHost: x\r\nX-LPS-Token: tok123\r\n\r\n")
    check(got.startsWith("HTTP/1.1 200 ") && got.contains("X-Frame-Options: DENY") && got.endsWith("}"), "socket: info")
    val body = "{\"changes\":{\"Server.port\":\"0\"}}"
    val got2 = raw(port, "POST /api/validate HTTP/1.1\r\nX-LPS-Token: tok123\r\nX-LPS: 1\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body")
    check(got2.startsWith("HTTP/1.1 200 ") && got2.contains("\"code\":\"range\""), "socket: validate")
    check(raw(port, "GARBAGE\r\n\r\n").startsWith("HTTP/1.1 400 "), "socket: malformed request")
    check(raw(port, "POST /api/check HTTP/1.1\r\nContent-Length: 999999999\r\n\r\n").startsWith("HTTP/1.1 400 "), "socket: too large refused")
    val np = http.setNetwork(true, 38080)
    check(np in 38080 until 38100 && http.networkPort == np, "network listener on")
    check(raw(np, "GET /api/info HTTP/1.1\r\nX-LPS-Token: tok123\r\n\r\n").startsWith("HTTP/1.1 200 "), "network listener answers")
    check(http.setNetwork(true, 38080) == np, "same port kept")
    check(http.setNetwork(false, 38080) == 0 && http.networkPort == 0 && http.localPort == port, "network off, inside the phone still on")
    http.stop()
    check(http.localPort == 0, "stopped")
}

fun problemTextChecks() {
    val timeout = java.net.SocketTimeoutException("failed to connect to /192.168.50.1 (port 21) from /192.168.1.230 (port 50454) after 10000ms")
    val t1 = Connect.problemText(timeout, 10)
    val t2 = Connect.problemText(java.net.SocketTimeoutException("failed to connect to /192.168.50.1 (port 21) from /192.168.1.230 (port 50456) after 10000ms"), 10)
    check(t1 == t2, "problem text: the same at each try")
    check(t1.startsWith("no answer in 10 s"), "problem text: timeout")
    check(!t1.contains("50454"), "problem text: no local port")
    check(Connect.problemText(java.net.ConnectException("failed to connect to /192.168.1.212 (port 21) from /192.168.1.230 (port 40000): connect failed: ECONNREFUSED (Connection refused)"), 10)
        .contains("refuses the connection"), "problem text: refused")
    check(Connect.problemText(java.net.ConnectException("connect failed: EHOSTUNREACH (No route to host)"), 10)
        .contains("cannot be reached"), "problem text: unreachable")
    check(Connect.problemText(java.net.UnknownHostException("nas.local"), 10).contains("not known"), "problem text: unknown name")
    check(Connect.problemText(FtpReplyException(530, "530 Login incorrect."), 10) == "530 Login incorrect", "problem text: FTP answer kept")
    check(Connect.problemText(java.io.IOException("the server closed the connection"), 10) == "the server closed the connection", "problem text: other texts kept")
    check(Connect.problemText(java.io.IOException(), 10) == "IOException", "problem text: no message")
}

fun main(args: Array<String>) {
    configChecks()
    if (args.isNotEmpty()) { schemaChecks(args[0]); apiChecks(args[0]) } else { failed++; println("FAILED: the repository folder is missing (scripts/run-host-checks.ps1 passes it)") }
    loopChecks()
    subnetChecks()
    ftpChecks()
    connectChecks()
    problemTextChecks()
    discoveryChecks()
    oldAndroidChecks()
    println("$checks checks, $failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}

/** The Devices list: the same protocol and the same bytes as Live Photo Show Basic (its checks have the full set). */
fun discoveryChecks() {
    // this device answers once on each of its networks: one line only
    fun dev(a: String, me: Boolean) = mapOf<String, Any?>("address" to a, "self" to me)
    val many = listOf(dev("127.0.0.1", true), dev("192.168.56.1", true), dev("192.168.43.1", true), dev("192.168.43.20", false))
    check(Discovery.oneSelf(many, "192.168.43.1").map { it["address"] } == listOf("192.168.43.1", "192.168.43.20"), "this device once: its main network")
    check(Discovery.oneSelf(many, null).map { it["address"] } == listOf("192.168.56.1", "192.168.43.20"), "this device once: not 127.x without a main network")
    check(Discovery.oneSelf(listOf(dev("127.0.0.1", true), dev("169.254.3.4", true)), null).map { it["address"] } == listOf("127.0.0.1"), "this device once: else the first")
    check(Discovery.oneSelf(listOf(dev("192.168.1.5", false), dev("192.168.50.9", false)), null).size == 2, "other devices all stay")
    Discovery.primaryAddress().let { check(it == null || it.count { c -> c == '.' } == 3, "main network address: $it") }
    println("Devices list (discovery)")
    val ip = { a: String -> java.net.InetAddress.getByName(a) }
    check(Discovery.isPrivate(ip("192.168.50.23")) && Discovery.isPrivate(ip("10.0.0.1")) && !Discovery.isPrivate(ip("8.8.8.8")) &&
        !Discovery.isPrivate(ip("172.32.0.1")), "private addresses")
    fun fields(name: String, port: Int) = mapOf<String, Any?>("product" to "lps-send", "name" to "Live Photo Show Send", "version" to "0.3.3",
        "platform" to "android", "device_name" to name, "port" to port)
    val reply = Discovery.replyBytes(fields("Galaxy A50", 8080))
    check(String(reply, Charsets.UTF_8) == "{\"lps_discovery\":1,\"product\":\"lps-send\",\"name\":\"Live Photo Show Send\",\"version\":\"0.3.3\"," +
        "\"platform\":\"android\",\"device_name\":\"Galaxy A50\",\"port\":8080}", "reply bytes")
    check(Discovery.parseReply(reply, reply.size, ip("192.168.50.23"))?.get("url") == "http://192.168.50.23:8080/", "reply read back")
    check(Discovery.parseReply("{\"lps_discovery\":1,\"port\":true}".toByteArray(), 31, ip("10.0.0.1")) == null, "bad reply refused")
    val r = Discovery { fields("Galaxy A50", 8080) }
    val req = Discovery.REQUEST.toByteArray()
    check(r.answer(req, req.size, ip("8.8.8.8"), 0.0) == null && r.answer(req, req.size, ip("192.168.50.1"), 0.0) != null, "answers only the local network")
    val a = Discovery { fields("Galaxy A50", 8080) }
    val pa = a.start(0)
    val found = try { Discovery.find(listOf(java.net.InetSocketAddress("127.0.0.1", pa)), 500, 8080) } finally { a.stop() }
    check(found.size == 1 && found[0]["device_name"] == "Galaxy A50" && found[0]["self"] == true, "found on this computer: $found")
}


/** Copy the settings to other phones (POST /api/copy): two phones with fake files and a fake network. */
private fun copyChecks(schemaJson: String) {
    class Phone(name: String, val password: String, val product: String = "lps-send") {
        var file = Connect.setValue(Connect.setValue(DEFAULT_INI, "Device", "name", name), "Web", "password", password)
        val api = SettingsApi(schemaJson, object : SettingsApi.Store {
            override fun read() = file
            override fun write(text: String) { file = text }
        }, info = { mapOf("product" to product, "name" to "Live Photo Show Send", "platform" to "android", "device_name" to name) },
            onSaved = { _, _ -> }, devices = { emptyList() })
    }
    val a = Phone("Camera 1", "pass-a")
    val b = Phone("Camera 2", "pass-b")
    val basic = Phone("Screen", "pass-c", "lps-basic")
    val net = SettingsCopy.Call { base, method, path, password, body ->
        val p = when (base) { "http://192.168.50.2:8080" -> b; "http://192.168.50.3:8080" -> basic; else -> null }
        if (p == null) 0 to emptyMap<String, Any?>()
        else if (password != p.password) 401 to emptyMap<String, Any?>()
        else p.api.handle(method, path, if (body == null) "" else Json.write(body)).let { it.code to (Json.parse(it.body) as Map<*, *>) }
    }
    a.api.copyCall = net
    fun copy(body: Any?): Pair<Int, Map<*, *>> = a.api.handle("POST", "/api/copy", if (body is String) body else Json.write(body)).let {
        it.code to (Json.parse(it.body) as Map<*, *>)
    }
    fun statuses(r: Pair<Int, Map<*, *>>) = (r.second["results"] as List<*>).map { (it as Map<*, *>)["status"] }
    val values = mapOf("Server.port" to "2121", "Photos.location" to "DCIM/Other")
    val r1 = copy(mapOf("targets" to listOf("http://192.168.50.2:8080/"), "password" to "pass-b", "values" to values))
    check(r1.first == 200 && statuses(r1) == listOf("copied") && b.file.contains("port = 2121") && b.file.contains("location = DCIM/Other") &&
        b.file.contains("name = Camera 2") && b.file.contains("password = pass-b"), "copy: copied, its name and password kept: ${r1.second}")
    check(statuses(copy(mapOf("targets" to listOf("http://192.168.50.2:8080/"), "password" to "pass-b", "values" to values))) == listOf("same"), "copy: the same")
    check(statuses(copy(mapOf("targets" to listOf("http://192.168.50.2:8080/"), "values" to values))) == listOf("password"), "copy: wrong password")
    val before = b.file
    check(statuses(copy(mapOf("targets" to listOf("http://192.168.50.2:8080/"), "password" to "pass-b", "values" to mapOf("Server.port" to "0")))) == listOf("errors") &&
        b.file == before, "copy: the other phone checks the settings")
    check(statuses(copy(mapOf("targets" to listOf("http://192.168.50.3:8080/", "http://192.168.50.4:8080/", "http://8.8.8.8:8080/"), "password" to "pass-c",
        "values" to values))) == listOf("other", "unreachable", "invalid") && !basic.file.contains("DCIM/Other"), "copy: not to Basic, nobody, not local")
    check(copy(mapOf("targets" to "x", "values" to values)).first == 400 && copy(mapOf("targets" to listOf("http://192.168.50.2:8080/"))).first == 400 &&
        copy("nope").first == 400, "copy: bad requests")
    val noDevices = SettingsApi(schemaJson, object : SettingsApi.Store {
        override fun read() = DEFAULT_INI
        override fun write(text: String) {}
    }, info = { emptyMap() }, onSaved = { _, _ -> })
    check(noDevices.handle("POST", "/api/copy", "{}").code == 404, "copy: not without the devices list")
}

/** Android 6 and 7: java.util.Base64 is missing (Base64Text); the settings page needs WebView 86 (WebViewCheck). */
fun oldAndroidChecks() {
    println("Old Android (6 to 8)")
    val rnd = java.util.Random(7)
    var same = true
    for (n in 0..40) {
        val bytes = ByteArray(n).also { rnd.nextBytes(it) }
        val std = java.util.Base64.getEncoder().encodeToString(bytes)
        if (Base64Text.encode(bytes) != std || !Base64Text.decode(std).contentEquals(bytes)) same = false
        if (!Base64Text.decode(std.trimEnd('=')).contentEquals(bytes)) same = false
    }
    check(same, "Base64Text = java.util.Base64, 0 to 40 bytes, with and without padding")
    check(Base64Text.encode("lps:livephotoshow".toByteArray()) == "bHBzOmxpdmVwaG90b3Nob3c=", "Basic login encoded")
    for (bad in listOf("a", "ab!c", "abc===", "ab=c", "a=bc", "abcde"))
        check(try { Base64Text.decode(bad); false } catch (e: IllegalArgumentException) { true }, "not Base64: $bad")
    check(SettingsHttp.passwordOk("Basic " + Base64Text.encode("lps:secret-1".toByteArray()), "secret-1") &&
        !SettingsHttp.passwordOk("Basic !!!", "secret-1"), "page password checked with Base64Text")
    val ua106 = "Mozilla/5.0 (Linux; Android 6.0.1; SM-G920F Build/MMB29K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/106.0.5249.126 Mobile Safari/537.36"
    val ua51 = "Mozilla/5.0 (Linux; Android 6.0.1; SM-G920F Build/MMB29K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/51.0.2704.81 Mobile Safari/537.36"
    check(WebViewCheck.chromeMajor(ua106) == 106 && WebViewCheck.refusal(ua106) == "", "WebView 106 (Android 6 updated): the page")
    check(WebViewCheck.refusal(ua51).contains("86 or later: this device has 51"), "WebView 51 (Android 6 as sold): the text editor")
    check(WebViewCheck.refusal(null).isNotEmpty(), "no WebView: the text editor")
}
