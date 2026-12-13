package dev.bugeye.runtime.privacy

/**
 * Masks text the app wrote, such as crash messages. Vectors: `spec/fixtures/redaction/free-text.json`.
 * In order: the body rule (JSON keys), URLs with the URL rule, `Bearer`/`Basic` credentials, then every
 * `name=value` or `name: value` whose name is sensitive, masking the value to the next space, `&`, `;`, `,`
 * or quote. An `=` inside the value belongs to it. A name that is not sensitive is skipped past its
 * separator only, so a secret right after it is still found.
 */
internal object FreeText {

    private val URL = Regex("""https?://[^\s"'<>]+""")
    private val BEARER = Regex("""(?i)\b(bearer)(\s+)[A-Za-z0-9._~+/=\-]+""")
    private val BASIC = Regex("""\b(Basic)(\s+)[A-Za-z0-9+/=]{8,}""")
    private val PAIR = Regex("""([A-Za-z0-9_.\-]+)(\s*[=:]\s*)""")
    private const val STOPS = "&;,\"'"

    fun mask(text: String): String {
        var out = Redactor.maskBody(text)
        out = URL.replace(out) { Redactor.maskUrl(it.value) }
        out = BEARER.replace(out) { it.groupValues[1] + it.groupValues[2] + Redactor.MASK }
        out = BASIC.replace(out) { it.groupValues[1] + it.groupValues[2] + Redactor.MASK }
        return maskPairs(out)
    }

    private fun maskPairs(text: String): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (true) {
            val match = PAIR.find(text, at) ?: break
            val start = match.range.last + 1
            out.append(text, at, start)
            if (!Redactor.isSensitiveName(match.groupValues[1])) {
                at = start
                continue
            }
            val end = valueEnd(text, start)
            if (end == start) {
                at = start
                continue
            }
            val quote = text[start].takeIf { it == '"' || it == '\'' }
            if (quote != null) {
                out.append(quote).append(Redactor.MASK)
                if (end > start + 1 && text[end - 1] == quote) out.append(quote)
            } else {
                out.append(Redactor.MASK)
            }
            at = end
        }
        out.append(text, at, text.length)
        return out.toString()
    }

    private fun valueEnd(text: String, start: Int): Int {
        if (start >= text.length) return start
        val first = text[start]
        if (first == '"' || first == '\'') {
            val close = text.indexOf(first, start + 1)
            return if (close < 0) text.length else close + 1
        }
        var end = start
        while (end < text.length && !text[end].isWhitespace() && text[end] !in STOPS) end++
        return end
    }
}
