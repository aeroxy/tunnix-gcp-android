package wtf.oops.aero.tunnix.core

/** Keeps tokens, cookies and passwords out of anything the app logs or lets people share. */
object Redact {
    private val rules = listOf(
        Regex("""(Bearer\s+)[A-Za-z0-9._~+/=-]+""") to "$1<redacted>",
        Regex("""(Authorization=)[^;\s"']+""") to "$1<redacted>",
        // Triple-quoted values first, through their closing quotes (or the end of the line); then
        // basic strings, whose escaped quotes (\") must not end them early; then the rest. A plain
        // string, since the pattern itself holds triple quotes.
        Regex(
            "(?i)(password\\s*[=:]\\s*)" +
                "(\"\"\"(?:.*?\"\"\"+|.*)|'''(?:.*?'''+|.*)|\"(?:[^\"\\\\]|\\\\.)*\"?|'[^']*'?|\\S+)",
        ) to "\$1<redacted>",
        Regex("""("?(?:refresh_token|client_secret|access_token|accessToken)"?\s*[:=]\s*"?)[^"\s,&}]+""") to "$1<redacted>",
    )
    private val ansi = Regex("""\u001B\[[0-9;]*[A-Za-z]""")

    fun secrets(text: String): String = rules.fold(text) { acc, (pattern, replacement) -> pattern.replace(acc, replacement) }

    /** Also drops the terminal colour codes tunnix's log lines carry. */
    fun logLine(text: String): String = secrets(ansi.replace(text, ""))
}
