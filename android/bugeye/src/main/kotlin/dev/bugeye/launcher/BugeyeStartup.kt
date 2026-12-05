package dev.bugeye.launcher

import android.content.Context
import android.util.Log
import androidx.startup.Initializer
import dev.bugeye.core.Bugeye

/**
 * Starts Bugeye at process start. Declared as an `androidx.startup` initializer in this
 * library's manifest, so a host app needs no wiring. To opt out, remove the entry with
 * `tools:node="remove"` and call [Bugeye.install] yourself.
 */
class BugeyeStartup : Initializer<Bugeye> {

    override fun create(context: Context): Bugeye {
        Bugeye.install(context)
        Log.d(TAG, "installed")
        return Bugeye
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()

    private companion object {
        const val TAG = "Bugeye"
    }
}
