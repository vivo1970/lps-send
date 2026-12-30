package local.lpssend

/**
 * A problem of the settings, attached to its setting when it has one (docs/SETTINGS-DESIGN.md of Live Photo Show
 * Basic). [level] "error" blocks saving and sending; "warning" is shown, saving is allowed. [code] is a short
 * stable word (range, number, bool, invalid, empty, spaces, unknown, syntax) or the id of a schema rule.
 */
data class Problem(
    val section: String?,
    val key: String?,
    val line: Int,
    val level: String,
    val code: String,
    val message: String,
) {
    val isError: Boolean get() = level == ERROR

    /** One line as in the settings editor: "Line 12: [Server] port = 0 must be between 1 and 65535." */
    val text: String
        get() = (if (line > 0) "Line $line: " else "") + (if (section != null && key != null) "[$section] $key " else "") + message

    companion object {
        const val ERROR = "error"
        const val WARNING = "warning"
    }
}

/**
 * The settings schema (assets/settings-schema.json): every setting with its type, range, default, explanation and
 * examples, and the rules between settings. It describes the settings for the form; Config.check stays the authority
 * on errors, and the host checks keep the two in agreement.
 */
class Schema(
    val product: String,
    val version: Int,
    val file: String,
    val sections: List<Section>,
    val rules: List<Rule>,
) {
    class Section(val name: String, val label: String, val help: String, val settings: List<Setting>)

    class Option(val value: String, val label: String, val help: String)

    class Setting(
        val section: String,
        val key: String,
        val type: String,
        val default: String,
        val level: String,
        val label: String,
        val help: String,
        val examples: List<String>,
        val min: Long?,
        val max: Long?,
        val unit: String,
        val allowEmpty: Boolean,
        val emptyMeans: String,
        val patternHelp: String,
        val options: List<Option>,
        val minCount: Int,
        val minLen: Int,
        val maxLen: Int,
    ) {
        val id: String get() = "$section.$key"

        /** What can be written, shown with every problem of this setting. */
        val hint: String
            get() {
                val u = if (unit.isNotEmpty()) " $unit" else ""
                val ex = examples.filter { it.isNotEmpty() }
                val base = when (type) {
                    "bool" -> "Write true or false."
                    "int", "number" -> "Write a ${if (type == "int") "whole " else ""}number from $min to $max$u."
                    "port" -> "Write a port number from 1 to 65535."
                    "choice" -> "Write one of: ${options.joinToString(", ") { it.value }}."
                    "multichoice" -> "Write ${if (minCount > 0) "at least $minCount of" else "any of"}: " +
                        "${options.joinToString(", ") { it.value }}, separated by commas."
                    "host" -> "Write an IPv4 address such as ${ex.firstOrNull() ?: "192.168.50.1"}, or a name."
                    "ipv4" -> "Write an IPv4 address such as ${ex.firstOrNull() ?: "192.168.50.1"}."
                    "path" -> "Write a folder such as ${ex.firstOrNull() ?: "DCIM/Camera"}, without '..'."
                    "text" -> if (patternHelp.isNotEmpty()) "Write $patternHelp." else if (maxLen > 0) "Write at most $maxLen characters." else "Write a text."
                    "password" -> if (minLen > 0) "Write a password of $minLen to ${if (maxLen > 0) maxLen else 64} characters." else "Write the password."
                    else -> ""
                }
                val empty = if (allowEmpty && emptyMeans.isNotEmpty()) " Empty = $emptyMeans." else ""
                val more = if (type in setOf("text", "host", "port") && ex.size > 1) " Examples: ${ex.joinToString(", ")}." else ""
                return base + empty + more
            }
    }

    /** A rule between settings; only the fields the form needs (the parser applies it). */
    class Rule(val id: String, val level: String, val fields: List<String>, val message: String)

    fun setting(section: String, key: String): Setting? =
        sections.firstOrNull { it.name.equals(section, true) }?.settings?.firstOrNull { it.key.equals(key, true) }

    val settings: List<Setting> get() = sections.flatMap { it.settings }

    companion object {
        fun load(json: String): Schema {
            val root = Json.parse(json) as? Map<*, *> ?: throw Json.Error("the schema is not a JSON object")
            fun Map<*, *>.str(k: String, def: String = "") = (this[k] as? String) ?: def
            fun Map<*, *>.long(k: String) = (this[k] as? Number)?.toLong()
            fun Map<*, *>.list(k: String) = (this[k] as? List<*>) ?: emptyList<Any?>()
            val sections = root.list("sections").map { so ->
                val s = so as Map<*, *>
                val name = s.str("name")
                Section(name, s.str("label", name), s.str("help"), s.list("settings").map { xo ->
                    val x = xo as Map<*, *>
                    Setting(
                        section = name,
                        key = x.str("key"),
                        type = x.str("type"),
                        default = x.str("default"),
                        level = x.str("level", "basic"),
                        label = x.str("label", x.str("key")),
                        help = x.str("help"),
                        examples = x.list("examples").map { it.toString() },
                        min = x.long("min"),
                        max = x.long("max"),
                        unit = x.str("unit"),
                        allowEmpty = x["allow_empty"] == true,
                        emptyMeans = x.str("empty_means"),
                        patternHelp = x.str("pattern_help"),
                        options = x.list("options").map { oo ->
                            val o = oo as Map<*, *>
                            Option(o.str("value"), o.str("label", o.str("value")), o.str("help"))
                        },
                        minCount = x.long("min_count")?.toInt() ?: 0,
                        minLen = x.long("min_len")?.toInt() ?: 0,
                        maxLen = x.long("max_len")?.toInt() ?: 0,
                    )
                })
            }
            val rules = root.list("rules").map { ro ->
                val r = ro as Map<*, *>
                Rule(r.str("id"), r.str("level", Problem.ERROR), r.list("fields").map { it.toString() }, r.str("message"))
            }
            return Schema(root.str("product"), root.long("schema_version")?.toInt() ?: 0, root.str("file"), sections, rules)
        }
    }
}
