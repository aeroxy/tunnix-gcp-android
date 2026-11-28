package wtf.oops.aero.tunnix.core

/** Just enough TOML to write tunnix's config and read one string setting back. */
object Toml {

    /** [value] as a TOML basic string, quotes included. */
    fun string(value: String): String = buildString {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' || c == '\u007f' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    /** The value of a `key = "..."` or `key = '...'` line (a trailing comment is fine), else null. */
    fun stringValue(line: String, key: String): String? {
        val match = Regex("""^\s*${Regex.escape(key)}\s*=\s*(.*)$""").find(line) ?: return null
        val rest = match.groupValues[1]
        return when {
            rest.startsWith("'") -> rest.indexOf('\'', 1).takeIf { it > 0 }?.let { rest.substring(1, it) }
            rest.startsWith("\"") -> basicString(rest)
            else -> null
        }
    }

    private fun basicString(text: String): String? {
        val out = StringBuilder()
        var i = 1
        while (i < text.length) {
            val c = text[i]
            if (c == '"') return out.toString()
            if (c != '\\') {
                out.append(c)
                i++
                continue
            }
            if (i + 1 >= text.length) return null
            val escape = text[i + 1]
            i += 2
            when (escape) {
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000c')
                'u', 'U' -> {
                    val digits = if (escape == 'u') 4 else 8
                    if (i + digits > text.length) return null
                    val code = text.substring(i, i + digits).toIntOrNull(16) ?: return null
                    if (!Character.isValidCodePoint(code)) return null
                    out.appendCodePoint(code)
                    i += digits
                }
                else -> return null
            }
        }
        return null
    }
}
