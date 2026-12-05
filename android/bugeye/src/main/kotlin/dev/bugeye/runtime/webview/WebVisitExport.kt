package dev.bugeye.runtime.webview

import dev.bugeye.runtime.privacy.Redactor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * A self-contained JSON dump of one session, for pasting into a bug report / chat. With [masked],
 * the token, payload, sensitive keys and URL parameters (also in the navigation list) are replaced by
 * a mask.
 */
internal fun WebSession.toShareableJson(masked: Boolean): String {
    val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    fun url(value: String) = if (masked) Redactor.maskUrl(value) else value
    return JSONObject().apply {
        put("title", title)
        put("when", dateFormat.format(Date(timestampMillis)))
        put("requestedUrl", url(requestedUrl))
        put("loadedUrl", url(loadedUrl))
        put(
            "attributes",
            JSONObject(
                if (masked) {
                    attributes.mapValues { (key, value) ->
                        if (Redactor.isSensitiveName(key)) Redactor.MASK else value
                    }
                } else {
                    attributes
                }
            )
        )
        put("authToken", if (masked && authToken.isNotBlank()) Redactor.MASK else authToken)
        val payload = payload
        put(
            "payload",
            when {
                payload == null -> JSONObject.NULL
                !masked -> payload
                else -> Redactor.maskJsonOrNull(payload) ?: Redactor.MASK
            },
        )
        put(
            "localStorage",
            JSONObject().apply {
                localStorage.forEach { entry ->
                    put(
                        entry.label,
                        when {
                            !masked -> entry.text
                            Redactor.isSensitiveName(entry.label) -> Redactor.MASK
                            else -> Redactor.maskStorageValue(entry.text, entry.key)
                        },
                    )
                }
            }
        )
        put(
            "navigations",
            JSONArray().apply {
                navigations.forEach {
                    put("${timeFormat.format(Date(it.timestampMillis))} ${it.phase.specName} ${url(it.url)}")
                }
            }
        )
    }.toString(2)
}

