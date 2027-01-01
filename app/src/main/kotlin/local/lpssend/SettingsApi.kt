package local.lpssend

import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The settings API of docs/SETTINGS-DESIGN.md (Live Photo Show Basic), without Android classes: the form page and the
 * expert mode talk to it as JSON. Config.check is the only judge of errors; nothing with an error is ever written.
 * The caller (SettingsHttp) has already checked who is asking.
 */
class SettingsApi(
    private val schemaJson: String,
    private val store: Store,
    private val info: () -> Map<String, Any?>,
    private val onSaved: (before: Config, after: Config) -> Unit,
    private val exportFolder: (() -> File)? = null,          // copies of the settings (Export / Import); null = none
    private val devices: (() -> List<Map<String, Any?>>)? = null,   // the programs on the network (Discovery.find)
) {
    interface Store {
        fun read(): String
        fun write(text: String)
    }

    class Response(val code: Int, val body: String, val type: String = "application/json; charset=utf-8",
                   val headers: Map<String, String> = emptyMap())

    /** The answer for SettingsHttp. */
    fun reply(method: String, path: String, body: String): SettingsHttp.Reply =
        handle(method, path, body).let { SettingsHttp.Reply(it.code, it.type, it.body.toByteArray(Charsets.UTF_8), it.headers) }

    val schema: Schema = Schema.load(schemaJson)
    private val lock = Any()

    /** How /api/copy reaches the other phones (the host checks give a fake one). */
    var copyCall: SettingsCopy.Call = SettingsCopy.http

    fun handle(method: String, path: String, body: String): Response = try {
        when ("$method $path") {
            "GET /api/info" -> ok(info() + mapOf("features" to
                (if (exportFolder != null) listOf("export", "import") else emptyList()) + (if (devices != null) listOf("devices", "copy") else emptyList())))
            "GET /api/devices" -> ok(mapOf("devices" to (devices ?: throw NotFound()).invoke()))
            "GET /api/schema" -> Response(200, schemaJson)
            "GET /api/values" -> current().let { (text, rev) -> ok(valuesOf(text, rev)) }
            "GET /api/text" -> current().let { (text, rev) -> ok(mapOf("revision" to rev, "text" to text)) }
            "GET /api/defaults" -> ok(defaults())
            "POST /api/validate" -> validate(obj(body))
            "POST /api/save" -> save(obj(body))
            "POST /api/check" -> ok(report(Config.check(text(obj(body))).second))
            "POST /api/save-text" -> saveText(obj(body))
            "POST /api/copy" -> {
                // Copy the settings to other phones: this phone sends them to the page of each one
                if (devices == null) throw NotFound()
                ok(SettingsCopy.copyAll(obj(body), "lps-send", "android", copyCall) ?: throw BadRequest("bad request"))
            }
            "GET /api/download" -> current().let { (text, _) ->
                Response(200, text, "application/octet-stream",
                    mapOf("Content-Disposition" to "attachment; filename=\"${exportFileName(deviceName(), Date())}\""))
            }
            "GET /api/exports" -> folder().let { f -> ok(mapOf("folder" to f.path, "files" to exports(f).map {
                mapOf("name" to it.name, "size" to it.length(), "time" to SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(it.lastModified())))
            })) }
            "POST /api/delete-export" -> {
                val name = obj(body)["name"] as? String ?: throw BadRequest("bad request")
                if (synchronized(lock) { deleteExport(folder(), name) }) ok(mapOf("deleted" to name))
                else Response(404, Json.write(mapOf("error" to "no such copy")))
            }
            "POST /api/export" -> synchronized(lock) { folder().let { f -> ok(mapOf("name" to exportCopy(f, current().first), "folder" to f.path)) } }
            else -> if (method == "GET" && path.startsWith("/api/exports/")) {
                val name = try { URLDecoder.decode(path.removePrefix("/api/exports/"), "UTF-8") } catch (e: Exception) { "" }
                readExport(folder(), name)?.let { ok(mapOf("text" to it)) } ?: Response(404, Json.write(mapOf("error" to "no such copy")))
            } else Response(404, Json.write(mapOf("error" to "not found")))
        }
    } catch (e: BadRequest) {
        Response(400, Json.write(mapOf("error" to e.message)))
    } catch (e: NotFound) {
        Response(404, Json.write(mapOf("error" to "not found")))
    } catch (e: Exception) {
        Response(500, Json.write(mapOf("error" to e.toString())))
    }

    private class BadRequest(msg: String) : Exception(msg)

    private fun ok(v: Any?) = Response(200, Json.write(v))

    private fun obj(body: String): Map<*, *> =
        (try { Json.parse(body) } catch (e: Json.Error) { throw BadRequest("not JSON: ${e.message}") }) as? Map<*, *>
            ?: throw BadRequest("a JSON object is expected")

    private fun text(o: Map<*, *>) = o["text"] as? String ?: throw BadRequest("'text' is missing")

    private fun current(): Pair<String, String> {
        val text = try { store.read() } catch (e: Exception) { DEFAULT_INI }
        return text to revision(text)
    }

    /** The value of every setting of the schema as written in the file (the default when it is not there). */
    fun values(text: String): Map<String, String> {
        val ini = IniFile.parse(text)
        val m = LinkedHashMap<String, String>()
        for (st in schema.settings) m[st.id] = ini.get(st.section, st.key) ?: st.default
        return m
    }

    private fun valuesOf(text: String, rev: String): Map<String, Any?> =
        mapOf("revision" to rev, "values" to values(text)) + report(Config.check(text).second)

    /** errors and warnings, each with its setting ("field") and what can be written there ("hint"). */
    fun report(problems: List<Problem>): Map<String, Any?> {
        fun one(p: Problem): Map<String, Any?> {
            val st = if (p.section != null && p.key != null) schema.setting(p.section, p.key) else null
            return linkedMapOf(
                "field" to st?.id, "section" to p.section, "key" to p.key, "line" to p.line, "level" to p.level,
                "code" to p.code, "message" to p.message, "text" to p.text, "hint" to (st?.hint ?: ""),
            )
        }
        return mapOf("errors" to problems.filter { it.isError }.map(::one), "warnings" to problems.filter { !it.isError }.map(::one))
    }

    /** The current text with the changes of the form ("Section.key" -> value), comments kept. */
    fun apply(text: String, changes: Any?): String {
        val m = changes as? Map<*, *> ?: throw BadRequest("'changes' must be an object")
        var t = text
        for ((k, v) in m) {
            val id = k.toString()
            val st = schema.settings.firstOrNull { it.id == id } ?: throw BadRequest("unknown setting '$id'")
            val value = when (v) {
                is String -> v
                is Boolean, is Number -> Json.write(v)
                else -> throw BadRequest("the value of '$id' must be a text")
            }
            if (value.any { it == '\n' || it == '\r' }) throw BadRequest("the value of '$id' must be one line")
            t = Connect.setValue(t, st.section, st.key, value)
        }
        return t
    }

    private fun validate(o: Map<*, *>): Response {
        val (text, _) = current()
        return ok(report(Config.check(apply(text, o["changes"])).second))
    }

    private fun save(o: Map<*, *>): Response = synchronized(lock) {
        val (text, rev) = current()
        if (o["revision"] != rev) return conflict(text, rev)
        write(text, apply(text, o["changes"]))
    }

    private fun saveText(o: Map<*, *>): Response = synchronized(lock) {
        val (text, rev) = current()
        if (o["revision"] != rev) return conflict(text, rev)
        write(text, text(o))
    }

    private fun conflict(text: String, rev: String) = Response(409, Json.write(
        mapOf("message" to "The settings were changed meanwhile (on the phone or another computer): the page shows them again.") +
            valuesOf(text, rev)))

    private fun write(before: String, after: String): Response {
        val (cfg, problems) = Config.check(after)
        if (problems.any { it.isError }) return Response(422, Json.write(report(problems)))
        store.write(after)
        try { onSaved(Config.check(before).first, cfg) } catch (_: Exception) {}
        return ok(valuesOf(after, revision(after)))
    }

    /** The default values, keeping the phone name and the page settings (nobody locks himself out). */
    private fun defaults(): Map<String, Any?> {
        val (text, _) = current()
        val now = values(text)
        var t = DEFAULT_INI
        for (id in KEEP_ON_DEFAULTS) {
            val st = schema.settings.first { it.id == id }
            t = Connect.setValue(t, st.section, st.key, now[id] ?: st.default)
        }
        return mapOf("values" to values(t), "text" to t)
    }

    // ---- copies of the settings file (Export / Import), kept in the app's folder

    private class NotFound : Exception("not found")

    private fun folder(): File = exportFolder?.invoke() ?: throw NotFound()

    private fun deviceName(): String = info()["device_name"]?.toString() ?: ""

    private fun exports(folder: File): List<File> =
        (folder.listFiles() ?: emptyArray()).filter { it.isFile && EXPORT_NAME.matches(it.name) }
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    private fun exportCopy(folder: File, text: String): String {
        folder.mkdirs()
        val base = exportFileName(deviceName(), Date())
        var name = base
        var i = 2
        while (File(folder, name).exists()) name = base.removeSuffix(".ini") + "-${i++}.ini"
        File(folder, name).writeText(text)
        for (old in exports(folder).drop(MAX_EXPORTS)) old.delete()
        return name
    }

    private fun deleteExport(folder: File, name: String): Boolean {
        if (!EXPORT_NAME.matches(name) || name.contains("..")) return false
        val f = File(folder, name)
        return f.isFile && f.delete()
    }

    private fun readExport(folder: File, name: String): String? {
        if (!EXPORT_NAME.matches(name) || name.contains("..")) return null
        return try { File(folder, name).readText().removePrefix("\uFEFF") } catch (e: Exception) { null }
    }

    companion object {
        const val MAX_EXPORTS = 20
        private val EXPORT_NAME = Regex("^lps-send-[A-Za-z0-9._-]+\\.ini$")

        /** lps-send-<device>-<YYYYMMDD-HHMMSS>.ini, with only letters, digits, '_' and '-' (as Live Photo Show Basic). */
        fun exportFileName(device: String, now: Date): String {
            val d = device.replace(Regex("[^A-Za-z0-9_]"), "-").replace(Regex("-+"), "-").trim('-').take(40).trim('-').ifEmpty { "device" }
            return "lps-send-$d-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(now)}.ini"
        }

        val KEEP_ON_DEFAULTS = listOf("Device.name", "Web.enabled", "Web.port", "Web.password")

        fun revision(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
    }
}
