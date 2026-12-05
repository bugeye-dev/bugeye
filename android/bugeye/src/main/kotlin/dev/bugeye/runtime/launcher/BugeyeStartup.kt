package dev.bugeye.runtime.launcher

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.startup.Initializer
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.DefaultRuntime

/**
 * Starts the runtime at process start. Declared as an `androidx.startup` initializer in this
 * library's manifest, so a host app needs no wiring.
 *
 * The runtime only starts in the app's main process (the one named after the package), and only in
 * debuggable builds, unless the manifest sets the `dev.bugeye.allowInReleaseBuilds` meta-data to
 * `true`. In order it attaches itself to [Bugeye], installs the uncaught-exception handler, and
 * posts the real start to the main looper so it runs after `Application.onCreate`, once the host
 * has called `Bugeye.configure`. In any other process the facade stays a silent no-op.
 *
 * To opt out, remove this initializer's `<meta-data>` with `tools:node="remove"` and start the
 * runtime yourself from a debug source set.
 */
internal class BugeyeStartup : Initializer<Bugeye> {

    override fun create(context: Context): Bugeye {
        val application = context.applicationContext as Application
        if (!ProcessCheck.isMainProcess(ProcessCheck.currentProcessName(), application.packageName)) {
            return Bugeye
        }
        if (!isAllowed(application)) {
            Log.i(TAG, "Not started: the app is not debuggable and ${ReleaseGuard.ALLOW_IN_RELEASE_KEY} is not set.")
            // A QA build that once allowed Bugeye may have left its launcher shortcut behind.
            EntryIo.run { AppShortcut.remove(application) }
            return Bugeye
        }
        val runtime = DefaultRuntime(application)
        Bugeye.attachRuntime(runtime)
        runtime.installCrashHandler()
        Handler(Looper.getMainLooper()).post { runtime.start() }
        Log.d(TAG, "attached")
        return Bugeye
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()

    private fun isAllowed(application: Application): Boolean =
        ReleaseGuard.isAllowed(application.applicationInfo.flags, allowsRelease(application))

    private fun allowsRelease(application: Application): Boolean? = runCatching {
        val info = application.packageManager
            .getApplicationInfo(application.packageName, PackageManager.GET_META_DATA)
        info.metaData?.takeIf { it.containsKey(ReleaseGuard.ALLOW_IN_RELEASE_KEY) }
            ?.getBoolean(ReleaseGuard.ALLOW_IN_RELEASE_KEY, false)
    }.getOrNull()

    private companion object {
        const val TAG = "Bugeye"
    }
}
