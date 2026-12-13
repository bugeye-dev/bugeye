package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.privacy.Redactor

/** For text the app wrote, such as crash messages: the body rule, then `name=value` and bearer tokens. */
internal object BridgeFreeText {

    private val PAIR = Regex("""([A-Za-z0-9_.\-]+)(\s*[=:]\s*)("[^"]*"|'[^']*'|[^\s,;&)}\]"']+)""")
    private val BEARER = Regex("""(?i)\b(bearer|basic)(\s+)[A-Za-z0-9._~+/=\-]{8,}""")

    fun mask(text: String): String {
        val bearer = BEARER.replace(Redactor.maskBody(text)) { it.groupValues[1] + it.groupValues[2] + Redactor.MASK }
        return PAIR.replace(bearer) { match ->
            if (Redactor.isSensitiveName(match.groupValues[1])) {
                match.groupValues[1] + match.groupValues[2] + Redactor.MASK
            } else {
                match.value
            }
        }
    }
}
