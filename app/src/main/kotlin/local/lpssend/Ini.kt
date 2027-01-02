package local.lpssend

import java.util.Locale

/**
 * Minimal INI reader (the same as Live Photo Show Basic): [sections], key = value, full-line comments with ; or #.
 * Remembers line numbers and reports malformed lines, settings outside a section and repeated settings.
 */
class IniFile private constructor() {
    private val data = LinkedHashMap<String, LinkedHashMap<String, String>>()   // lower-case section -> lower-case key -> value
    private val keyLines = HashMap<String, Int>()
    private val keyNames = HashMap<String, String>()
    private val sectionLines = LinkedHashMap<String, Int>()
    private val sectionNames = HashMap<String, String>()
    private val used = HashSet<String>()
    private val known = LinkedHashMap<String, MutableList<String>>()             // everything the program asks for
    private val problems = ArrayList<Pair<Int, String>>()
    private val renamed = HashMap<String, String>()                              // id -> the old name it was written with

    fun get(section: String, key: String): String? {
        val s = section.lowercase(Locale.ROOT)
        val k = key.lowercase(Locale.ROOT)
        val keys = known.getOrPut(s) { ArrayList() }
        if (key !in keys) keys.add(key)
        if (!sectionNames.containsKey(s)) sectionNames[s] = section
        val v = data[s]?.get(k) ?: return null
        used.add("$s.$k")
        return v
    }

    fun line(section: String, key: String): Int = keyLines[section.lowercase(Locale.ROOT) + "." + key.lowercase(Locale.ROOT)] ?: 0

    /** Structural problems plus unknown sections and settings, with line numbers. */
    fun problems(): List<Pair<Int, String>> {
        val result = ArrayList(problems)
        for ((s, line) in sectionLines) {
            if (known.containsKey(s)) continue
            result.add(line to "unknown section [${sectionNames[s]}]" + suggest(sectionNames[s]!!, known.keys.map { sectionNames[it] ?: it }, "[", "]") + ".")
        }
        for ((s, keys) in data) {
            val knownKeys = known[s] ?: continue
            for (k in keys.keys) {
                val id = "$s.$k"
                if (id in used) continue
                result.add(keyLines[id]!! to "unknown setting '${keyNames[id]}' in [${sectionNames[s]}]" + suggest(keyNames[id]!!, knownKeys, "", "") + ".")
            }
        }
        return result.sortedBy { it.first }
    }

    companion object {
        private const val INVALID = "\u0000invalid"

        /** Settings renamed in a later version ("section.old key" -> new key): older files keep working. None yet. */
        val OLD_KEY_NAMES = emptyMap<String, String>()

        fun parse(text: String): IniFile {
            val ini = IniFile()
            var section: String? = null
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            for ((i, raw) in lines.withIndex()) {
                val no = i + 1
                var line = raw.trim()
                if (i == 0) line = line.removePrefix("\uFEFF").trim()
                if (line.isEmpty() || line[0] == ';' || line[0] == '#') continue
                if (line[0] == '[') {
                    if (line.last() != ']') {
                        ini.problems.add(no to "'$line' is not a valid section name (expected [Name]).")
                        section = INVALID
                        continue
                    }
                    val name = line.substring(1, line.length - 1).trim()
                    val s = name.lowercase(Locale.ROOT)
                    if (ini.sectionLines.containsKey(s)) ini.problems.add(no to "section [$name] appears again (first on line ${ini.sectionLines[s]}); keep one.")
                    else { ini.sectionLines[s] = no; ini.sectionNames[s] = name }
                    section = s
                    continue
                }
                val eq = line.indexOf('=')
                if (eq <= 0) {
                    ini.problems.add(no to "'${if (line.length > 40) line.substring(0, 40) + "..." else line}' is not a setting (expected name = value).")
                    continue
                }
                var key = line.substring(0, eq).trim()
                var oldKey: String? = null
                if (section != null && section != INVALID) {
                    OLD_KEY_NAMES["$section.${key.lowercase(Locale.ROOT)}"]?.let { oldKey = key; key = it }
                }
                var value = line.substring(eq + 1).trim()
                if (value.length >= 2 && value.first() == '"' && value.last() == '"') value = value.substring(1, value.length - 1)
                if (section == null) { ini.problems.add(no to "'$key' is before the first [section]."); continue }
                if (section == INVALID) continue
                val k = key.lowercase(Locale.ROOT)
                val sec = ini.data.getOrPut(section) { LinkedHashMap() }
                val id = "$section.$k"
                if (sec.containsKey(k)) {
                    val first = oldKey ?: ini.renamed[id]
                    ini.problems.add(no to if (first != null)
                        "[${ini.sectionNames[section]}] $key and its old name $first are both set (lines ${ini.keyLines[id]} and $no); keep only $key."
                    else "[${ini.sectionNames[section]}] $key appears again (first on line ${ini.keyLines[id]}); keep one.")
                    continue
                }
                oldKey?.let { ini.renamed[id] = it }
                sec[k] = value
                ini.keyLines[id] = no
                ini.keyNames[id] = key
            }
            return ini
        }

        private fun suggest(wrong: String, candidates: Collection<String>, pre: String, post: String): String {
            val best = candidates.minByOrNull { distance(wrong.lowercase(Locale.ROOT), it.lowercase(Locale.ROOT)) } ?: return ""
            val d = distance(wrong.lowercase(Locale.ROOT), best.lowercase(Locale.ROOT))
            return if (d > maxOf(2, wrong.length / 3)) "" else " (did you mean $pre$best$post?)"
        }

        private fun distance(a: String, b: String): Int {
            val d = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in 0..a.length) d[i][0] = i
            for (j in 0..b.length) d[0][j] = j
            for (i in 1..a.length) for (j in 1..b.length)
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            return d[a.length][b.length]
        }
    }
}
