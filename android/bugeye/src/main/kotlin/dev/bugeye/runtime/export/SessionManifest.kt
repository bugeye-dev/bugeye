package dev.bugeye.runtime.export

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

/** `manifest.json` of a `.bugeye` bundle (`session-manifest.schema.json`). */
internal data class SessionManifest(
    val createdAtMillis: Long,
    val app: App,
    val device: Device,
    val files: List<String>,
    val masked: Boolean,
    val notes: String? = null,
    val bugeyeVersion: String = BugeyeBuild.VERSION,
) {
    data class App(val id: String, val name: String? = null, val version: String? = null, val build: String? = null) {
        fun toJson(): JSONObject = JSONObject().put("id", id).apply {
            name?.let { put("name", it) }
            version?.let { put("version", it) }
            build?.let { put("build", it) }
        }

        companion object {
            /** Read from the package info of the host app. */
            @Suppress("DEPRECATION")
            fun current(context: Context): App {
                val info = try {
                    context.packageManager.getPackageInfo(context.packageName, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                val label = try {
                    context.applicationInfo.loadLabel(context.packageManager).toString()
                } catch (_: RuntimeException) {
                    null
                }
                val build = info?.let {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode.toString() else it.versionCode.toString()
                }
                return App(
                    id = context.packageName.ifEmpty { "unknown" },
                    name = label?.takeIf { it.isNotEmpty() },
                    version = info?.versionName?.takeIf { it.isNotEmpty() },
                    build = build,
                )
            }
        }
    }

    data class Device(
        val osVersion: String,
        val model: String,
        val locale: String? = null,
        val timeZone: String? = null,
        val platform: String = "android",
    ) {
        fun toJson(): JSONObject = JSONObject().put("platform", platform).put("osVersion", osVersion).put("model", model).apply {
            locale?.let { put("locale", it) }
            timeZone?.let { put("timeZone", it) }
        }

        companion object {
            fun current(): Device = Device(
                osVersion = Build.VERSION.RELEASE.orEmpty().ifEmpty { Build.VERSION.SDK_INT.toString() },
                model = Build.MODEL.orEmpty().ifEmpty { "unknown" },
                locale = Locale.getDefault().toLanguageTag(),
                timeZone = TimeZone.getDefault().id,
            )
        }
    }

    /** The manifest body, without the `format` and `version` envelope. */
    fun toJson(): JSONObject = JSONObject()
        .put("createdAt", createdAtMillis)
        .put("bugeyeVersion", bugeyeVersion)
        .put("app", app.toJson())
        .put("device", device.toJson())
        .put("files", org.json.JSONArray(files))
        .put("masked", masked)
        .apply { notes?.takeIf { it.isNotEmpty() }?.let { put("notes", it) } }

    companion object {
        const val FORMAT = "bugeye/session"
        const val FILE_NAME = "manifest.json"
    }
}
