package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.privacy.strictUtf8

/** Masked-export form of the rule; the rule on the device is never changed. */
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

/** Base64 bodies holding non-text bytes have no keys to mask. */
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
