package dev.bugeye.runtime.theme

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.util.TypedValue

/** The host app's `colorPrimary`, read without an AppCompat or Material dependency. */
internal object HostAccent {

    /** From [activity]'s theme, else the application theme; null when the app sets none of its own. */
    fun read(activity: Activity?, context: Context): Int? =
        activity?.let { fromTheme(it.theme, it.resources, it.packageName) }
            ?: fromTheme(context.theme, context.resources, context.packageName)

    // By name on purpose: the app's attr only exists when it uses AppCompat or Material, which Bugeye does not depend on.
    @Suppress("DiscouragedApi")
    private fun fromTheme(theme: Resources.Theme, resources: Resources, packageName: String): Int? {
        // The app's own attr first, since that is what AppCompat and Material themes set.
        val appAttr = resources.getIdentifier("colorPrimary", "attr", packageName)
        return listOf(appAttr, android.R.attr.colorPrimary)
            .filter { it != 0 }
            .firstNotNullOfOrNull { colorOf(theme, resources, it) }
    }

    private fun colorOf(theme: Resources.Theme, resources: Resources, attr: Int): Int? {
        val value = TypedValue()
        if (!theme.resolveAttribute(attr, value, true)) return null
        if (value.type !in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) return null
        // A framework resource is the platform default theme, not a choice the app made.
        val fromFramework = value.resourceId != 0 && runCatching {
            resources.getResourcePackageName(value.resourceId) == "android"
        }.getOrDefault(false)
        return if (fromFramework) null else value.data
    }
}
