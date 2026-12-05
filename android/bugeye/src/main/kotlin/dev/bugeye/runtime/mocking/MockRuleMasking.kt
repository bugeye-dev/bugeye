package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.privacy.Redactor
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The rule as a masked export carries it (`spec/README.md`, session bundle). The rule on the device
 * is never changed.
 *
 * - A `respond` body goes through [Redactor.maskBody] by the rule's own `Content-Type`; a base64
 *   body that holds text is masked as text and written back as base64.
 * - Values of `respond.headers` and `match.headers` go through [Redactor.maskHeaderValue]: the mask
 *   for a sensitive name, the URL rule for a header whose value is an absolute URL.
 * - Values of sensitive names in `match.query` become the mask.
 * - `match.url.value` goes through [Redactor.maskUrl] when it is an absolute `http(s)` URL.
 */
internal fun MockRule.masked(): MockRule {
    val maskedHeaders = match.headers.map { condition ->
        val value = condition.value ?: return@map condition
        condition.copy(value = Redactor.maskHeaderValue(condition.name, value))
    }
    val maskedQuery = match.query.map { condition ->
        if (condition.value != null && Redactor.isSensitiveName(condition.name)) condition.copy(value = Redactor.MASK) else condition
    }
    val url = match.url.value
    val absolute = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
    val maskedUrl = if (absolute) match.url.copy(value = Redactor.maskUrl(url)) else match.url
    val maskedAction = when (val current = action) {
        is MockRule.Action.Respond -> {
            val contentType = current.headers.firstOrNull { it.name.equals("Content-Type", ignoreCase = true) }?.value
            current.copy(
                headers = current.headers.map { it.copy(value = Redactor.maskHeaderValue(it.name, it.value)) },
                body = maskedBody(current.body, current.bodyEncoding, contentType),
            )
        }
        else -> current
    }
    return copy(match = match.copy(url = maskedUrl, query = maskedQuery, headers = maskedHeaders), action = maskedAction)
}

/** A base64 body that holds text is masked as text; one that holds other bytes has no keys to mask. */
private fun maskedBody(body: String, encoding: MockBodyEncoding, contentType: String?): String = when (encoding) {
    MockBodyEncoding.UTF8 -> Redactor.maskBody(body, contentType)
    MockBodyEncoding.BASE64 -> {
        val text = Base64Codec.decode(body)?.let(::strictUtf8)
        if (text == null) {
            body
        } else {
            val masked = Redactor.maskBody(text, contentType)
            if (masked == text) body else Base64Codec.encode(masked.toByteArray(Charsets.UTF_8))
        }
    }
}

private fun strictUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: CharacterCodingException) {
    null
}
