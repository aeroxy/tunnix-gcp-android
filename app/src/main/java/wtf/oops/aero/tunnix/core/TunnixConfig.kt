package wtf.oops.aero.tunnix.core

/** The tunnix client's config.toml. tunnix re-reads it every few seconds, cookie included. */
object TunnixConfig {
    /** Cloud Shell's web host is built for browsers; tunnix-up's config sends a browser's agent too. */
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Mobile Safari/537.36"

    fun render(serverUrl: String, password: String, localPort: Int, cookie: String): String = buildString {
        appendLine("# Written by the Tunnix app on every connect; changes here are overwritten.")
        appendLine("[client]")
        appendLine("server_url = ${Toml.string(serverUrl)}")
        appendLine("password = ${Toml.string(password)}")
        appendLine("local_addr = ${Toml.string("${Networks.LOOPBACK_TEXT}:$localPort")}")
        // The app restarts tunnix itself after bringing Cloud Shell back, so a dead server should
        // make tunnix exit rather than retry forever.
        appendLine("max_reconnect_attempts = 3")
        appendLine()
        appendLine("[client.headers]")
        appendLine("Cookie = ${Toml.string(cookie)}")
        appendLine("User-Agent = ${Toml.string(USER_AGENT)}")
        appendLine()
        appendLine("[logging]")
        appendLine("level = \"info\"")
    }
}
