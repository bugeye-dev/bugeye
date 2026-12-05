package dev.bugeye.runtime.launcher

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.bugeye.runtime.R

/** The long-press launcher shortcut "Bugeye". Dynamic shortcuts exist from Android 7.1 (API 25). */
internal object AppShortcut {

    private const val TAG = "Bugeye"

    /** Publishes the shortcut unless that would push out one of the host app's own. */
    fun add(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        runCatching {
            val existing = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
            val manifest = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_MANIFEST).size
            val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
            if (ShortcutPolicy.decide(existing, max, staticCount = manifest) == ShortcutDecision.SKIP) {
                Log.d(TAG, "shortcut skipped: no free slot")
                return
            }
            val info = ShortcutInfoCompat.Builder(context, ShortcutPolicy.SHORTCUT_ID)
                .setShortLabel("Bugeye")
                .setLongLabel("Open Bugeye")
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_bugeye_shortcut))
                .setIntent(
                    Intent(context, BugeyeHostActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, info)
        }.onFailure { Log.d(TAG, "shortcut not published: ${it.message}") }
    }

    /** Removes the shortcut if present, e.g. left behind by an earlier build that allowed Bugeye. */
    fun remove(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        runCatching {
            ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(ShortcutPolicy.SHORTCUT_ID))
        }
    }
}
