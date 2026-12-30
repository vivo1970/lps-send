package local.lpssend

/**
 * Minimal JSON reader and writer (no Android classes: also used by the host checks). Objects are LinkedHashMap
 * (order kept), arrays List, numbers Long or Double, plus String, Boolean and null.
 */
object Json {
    class Error(msg: String) : Exception(msg)

    fun parse(text: String): Any? {
        val r = Reader(text)
        r.space()
        val v = r.value()
        r.space()
        if (r.i != text.length) throw Error("unexpected '${text[r.i]}' at ${r.i}")
        return v
    }

    fun write(v: Any?): String = StringBuilder().also { write(v, it) }.toString()

    private fun write(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(v, sb)
            is Boolean, is Int, is Long -> sb.append(v.toString())
            is Double -> sb.append(if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong().toString() else v.toString())
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(k.toString(), sb); sb.append(':'); write(x, sb)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) { if (!first) sb.append(','); first = false; write(x, sb) }
                sb.append(']')
            }
            else -> quote(v.toString(), sb)
        }
    }

    private fun quote(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch < ' ' || ch == '<' || ch == '>' || ch == '&' || ch == ' ' || ch == ' ' ->
                    sb.append("\\u").append(String.format("%04x", ch.code))
                else -> sb.append(ch)
            }
        }
        sb.append('"')
    }

    private class Reader(val s: String) {
        var i = 0
        var depth = 0

        fun space() { while (i < s.length && s[i] in " \t\r\n") i++ }

        fun value(): Any? {
            if (i >= s.length) throw Error("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw Error("unexpected '$c' at $i")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) throw Error("unexpected text at $i")
            i += w.length
            return v
        }

        private fun nest() { if (++depth > 64) throw Error("too deep") }

        private fun obj(): Map<String, Any?> {
            nest(); i++
            val m = LinkedHashMap<String, Any?>()
            space()
            if (i < s.length && s[i] == '}') { i++; depth--; return m }
            while (true) {
                space()
                if (i >= s.length || s[i] != '"') throw Error("name expected at $i")
                val k = str()
                space()
                if (i >= s.length || s[i] != ':') throw Error("':' expected at $i")
                i++; space()
                m[k] = value()
                space()
                if (i >= s.length) throw Error("unexpected end")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; depth--; return m }
                throw Error("',' or '}' expected at $i")
            }
        }

        private fun arr(): List<Any?> {
            nest(); i++
            val l = ArrayList<Any?>()
            space()
            if (i < s.length && s[i] == ']') { i++; depth--; return l }
            while (true) {
                space()
                l.add(value())
                space()
                if (i >= s.length) throw Error("unexpected end")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; depth--; return l }
                throw Error("',' or ']' expected at $i")
            }
        }

        private fun str(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw Error("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw Error("unterminated string")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw Error("bad escape")
                                sb.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: throw Error("bad escape"))
                                i += 4
                            }
                            else -> throw Error("bad escape '\\$e'")
                        }
                    }
                    c < ' ' -> throw Error("control character in string")
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Number {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i] in '0'..'9' || s[i] in ".eE+-")) i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: throw Error("bad number '$t'")
        }
    }
}
