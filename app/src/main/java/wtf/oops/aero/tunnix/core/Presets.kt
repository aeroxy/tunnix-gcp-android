package wtf.oops.aero.tunnix.core

/** A ready-made group of sites (and, where an app connects by address, networks) to add in one tap. */
class Preset(val name: String, val hosts: List<HostRule>, val networks: List<Cidr> = emptyList())

object Presets {
    val all: List<Preset> = listOf(
        preset(
            "Google",
            sites("google.com", "googleapis.com", "gstatic.com", "googleusercontent.com", "gvt1.com", "gvt2.com", "gmail.com"),
        ),
        preset(
            "YouTube",
            sites("youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "ggpht.com", "youtube-nocookie.com", "googleapis.com"),
        ),
        preset("ChatGPT", sites("openai.com", "chatgpt.com", "oaistatic.com", "oaiusercontent.com")),
        preset("Claude", sites("anthropic.com", "claude.ai", "claude.com")),
        preset("GitHub", sites("github.com", "githubusercontent.com", "githubassets.com", "github.io")),
        preset("X", sites("x.com", "twitter.com", "twimg.com", "t.co")),
        // Telegram's apps connect to its data centres by address, not by name; these are the
        // ranges Telegram publishes at core.telegram.org/resources/cidr.txt.
        preset(
            "Telegram",
            sites("telegram.org", "t.me", "telegra.ph", "telesco.pe"),
            listOf(
                "91.105.192.0/23", "91.108.4.0/22", "91.108.8.0/22", "91.108.12.0/22", "91.108.16.0/22",
                "91.108.20.0/22", "91.108.56.0/22", "149.154.160.0/20", "185.76.151.0/24",
                "2001:67c:4e8::/48", "2001:b28:f23c::/48", "2001:b28:f23d::/48", "2001:b28:f23f::/48", "2a0a:f280::/32",
            ),
        ),
    )

    private fun sites(vararg names: String): List<HostRule> = names.map { HostRule(HostMatch.DOMAIN, it) }

    private fun preset(name: String, hosts: List<HostRule>, networks: List<String> = emptyList()) =
        Preset(name, hosts, networks.map { requireNotNull(Cidr.parse(it)) { it } })
}
