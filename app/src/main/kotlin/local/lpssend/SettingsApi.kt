package local.lpssend

import java.security.MessageDigest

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
) {
    interface Store {
        fun read(): String
        fun write(text: String)
    }

    class Response(val code: Int, val body: String) {
        val type: String get() = "application/json; charset=utf-8"
    }

    val schema: Schema = Schema.load(schemaJson)
    private val lock = Any()

    fun handle(method: String, path: String, body: String): Response = try {
        when ("$method $path") {
            "GET /api/info" -> ok(info())
            "GET /api/schema" -> Response(200, schemaJson)
            "GET /api/values" -> current().let { (text, rev) -> ok(valuesOf(text, rev)) }
            "GET /api/text" -> current().let { (text, rev) -> ok(mapOf("revision" to rev, "text" to text)) }
            "GET /api/defaults" -> ok(defaults())
            "POST /api/validate" -> validate(obj(body))
            "POST /api/save" -> save(obj(body))
            "POST /api/check" -> ok(report(Config.check(text(obj(body))).second))
            "POST /api/save-text" -> saveText(obj(body))
            else -> Response(404, Json.write(mapOf("error" to "not found")))
        }
    } catch (e: BadRequest) {
        Response(400, Json.write(mapOf("error" to e.message)))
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

    companion object {
        val KEEP_ON_DEFAULTS = listOf("Device.name", "Web.enabled", "Web.port", "Web.password")

        fun revision(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
    }
}
