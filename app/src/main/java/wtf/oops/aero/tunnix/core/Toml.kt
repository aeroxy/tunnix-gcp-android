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

    /**
     * The value of a one-line `key = "..."`, `key = '...'`, `key = """..."""` or `key = '''...'''`
     * (a trailing comment is fine), else null. Strings spanning lines are out of scope.
     */
    fun stringValue(line: String, key: String): String? {
        val match = Regex("""^\s*${Regex.escape(key)}\s*=\s*(.*)$""").find(line) ?: return null
        val rest = match.groupValues[1]
        return when {
            rest.startsWith("'''") -> tripleEnd(rest, '\'')?.let { rest.substring(3, it) }
            rest.startsWith("\"\"\"") -> tripleEnd(rest, '"')?.let { unescape(rest.substring(3, it)) }
            rest.startsWith("'") -> rest.indexOf('\'', 1).takeIf { it > 0 }?.let { rest.substring(1, it) }
            rest.startsWith("\"") -> closingQuote(rest)?.let { unescape(rest.substring(1, it)) }
            else -> null
        }
    }

    /**
     * Where the content of the triple-quoted string opening [text] ends. The value may end in one or
     * two [quote]s of its own, so a run of four or five closing quotes ends with the delimiter's three.
     */
    private fun tripleEnd(text: String, quote: Char): Int? {
        val first = text.indexOf(quote.toString().repeat(3), 3)
        if (first < 0) return null
        var end = first
        while (end < first + 2 && end + 3 < text.length && text[end + 3] == quote) end++
        return end
    }

    /** Where the basic string opening [text] ends: its first quote not escaped by a backslash. */
    private fun closingQuote(text: String): Int? {
        var i = 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '"' -> return i
                else -> i++
            }
        }
        return null
    }

    /** A basic string's content with its escapes resolved; null for an invalid escape. */
    private fun unescape(content: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < content.length) {
            val c = content[i]
            if (c != '\\') {
                out.append(c)
                i++
                continue
            }
            if (i + 1 >= content.length) return null
            val escape = content[i + 1]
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
                    if (i + digits > content.length) return null
                    val code = content.substring(i, i + digits).toIntOrNull(16) ?: return null
                    if (!Character.isValidCodePoint(code)) return null
                    out.appendCodePoint(code)
                    i += digits
                }
                else -> return null
            }
        }
        return out.toString()
    }
}
