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
            "bool" -> check(errorOn(id, "maybe", "bool") && noErrorOn(id, "true") && noErrorOn(id, "false"), "$id true / false")
            "multichoice" -> {
                for (o in st.options) check(noErrorOn(id, o.value), "$id option ${o.value}: no error")
                check(errorOn(id, "png", "invalid"), "$id unknown option: error")
                if (st.minCount > 0) check(errorOn(id, "", "empty"), "$id empty: error")
            }
            "host" -> check(errorOn(id, "a b") && errorOn(id, "300.1.1.1") && noErrorOn(id, "192.168.1.20") && noErrorOn(id, "nas.local"), "$id host")
            "text" -> if (st.patternHelp.isNotEmpty()) check(errorOn(id, "a b", "spaces"), "$id pattern: error")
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

fun main(args: Array<String>) {
    configChecks()
    if (args.isNotEmpty()) schemaChecks(args[0]) else { failed++; println("FAILED: the repository folder is missing (scripts/run-host-checks.ps1 passes it)") }
    loopChecks()
    subnetChecks()
    ftpChecks()
    connectChecks()
    println("$checks checks, $failed failed")
    exitProcess(if (failed == 0) 0 else 1)
}
