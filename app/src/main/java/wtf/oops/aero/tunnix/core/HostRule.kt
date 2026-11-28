package wtf.oops.aero.tunnix.core

import java.net.IDN
import java.util.Locale

enum class HostMatch {
    /** The name and every name under it: `youtube.com` covers `www.youtube.com` and `m.youtube.com`. */
    DOMAIN,

    /** That one name only. */
    EXACT,

    /** Any name containing the text: `google` covers `google.com` and `googleapis.com`. */
    KEYWORD,
}

/** One entry in the list of sites that go through the tunnel (or stay off it). */
data class HostRule(val match: HostMatch, val value: String) {

    /** [host] must already be lowercase without a trailing dot, as DNS questions are here. */
    fun matches(host: String): Boolean = when (match) {
        HostMatch.DOMAIN -> host == value || host.endsWith(".$value")
        HostMatch.EXACT -> host == value
        HostMatch.KEYWORD -> value in host
    }

    fun encode(): String = "${match.name.lowercase(Locale.ROOT)}:$value"

    /** A few names with whether this rule covers each, so people can see what they're adding. */
    fun examples(): List<Pair<String, Boolean>> {
        val names = when (match) {
            HostMatch.DOMAIN -> listOf(value, "www.$value", "m.$value", "not$value")
            HostMatch.EXACT -> listOf(value, "www.$value", "api.$value")
            HostMatch.KEYWORD -> listOf("$value.com", "www.$value.net", "my$value.org", "example.com")
        }
        return names.distinct().map { it to matches(it) }
    }

    companion object {
        /** A rule as [encode] stored it. Unlike [fromInput], keeps a leading `www.` as saved. */
        fun decode(text: String): HostRule? {
            val match = HostMatch.entries.firstOrNull { text.startsWith(it.name.lowercase(Locale.ROOT) + ":") }
                ?: return null
            val value = text.substringAfter(':')
            val canonical = if (match == HostMatch.KEYWORD) keyword(value) else hostName(value, dropWww = false)
            return canonical?.let { HostRule(match, it) }
        }

        /**
         * Turns what someone typed or pasted (a URL, `www.example.com`, `*.example.com`) into a rule,
         * or null when it isn't a usable name.
         */
        fun fromInput(match: HostMatch, input: String): HostRule? {
            val value = if (match == HostMatch.KEYWORD) keyword(input) else hostName(input, dropWww = match == HostMatch.DOMAIN)
            return value?.let { HostRule(match, it) }
        }

        private fun keyword(input: String): String? {
            val text = input.trim().lowercase(Locale.ROOT)
            if (text.isEmpty() || text.length > 63) return null
            return text.takeIf { it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' } }
        }

        private fun hostName(input: String, dropWww: Boolean): String? {
            var text = input.trim()
            text = text.substringAfter("://", text)
            text = text.substringBefore('/').substringBefore('?').substringBefore('#')
            text = text.substringAfterLast('@')
            // An IPv6 address, bracketed or not, belongs in the network list instead; stripping a
            // "port" from 2001:db8::1 would otherwise leave the name "2001".
            if (text.startsWith('[') || text.count { it == ':' } > 1) return null
            text = text.substringBefore(':')
            text = text.removePrefix("*.").trim('.').lowercase(Locale.ROOT)
            if (text.isEmpty()) return null
            text = try {
                IDN.toASCII(text, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT)
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (text.length > 253 || Cidr.parseAddress(text) != null) return null
            val labels = text.split('.')
            if (!labels.all(::validLabel)) return null
            if (dropWww && labels.size > 2 && labels[0] == "www") text = text.removePrefix("www.")
            return text
        }

        private fun validLabel(label: String): Boolean =
            label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}
