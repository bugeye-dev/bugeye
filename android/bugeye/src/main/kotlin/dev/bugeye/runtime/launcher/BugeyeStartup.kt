package dev.bugeye.runtime.launcher

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.os.UserManagerCompat
import androidx.startup.Initializer
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.DefaultRuntime
import dev.bugeye.runtime.persist.BugeyeStorage

/**
 * Starts the runtime at process start, in the main process of debuggable builds only.
 * Set the `dev.bugeye.allowInReleaseBuilds` meta-data to `true` to allow other builds.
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
            StartupGuard.run("shortcut") { EntryIo.run { AppShortcut.remove(application) } }
            return Bugeye
        }
        StartupGuard.run("attach") {
            EarlyLifecycle.attach(application)
            val runtime = DefaultRuntime(application)
            Bugeye.attachRuntime(runtime)
            runtime.installCrashHandler()
            // Posted so start() runs after Application.onCreate, once the host has called configure.
            Handler(Looper.getMainLooper()).post {
                StartupGuard.whenUnlocked(application) { runtime.start() }
            }
        }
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

/** Startup runs inside the host's launch, so nothing it throws may reach the host. */
internal object StartupGuard {

    fun run(what: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            BugeyeStorage.warn("Startup failed at $what: $error")
        }
    }

    /** Direct-boot apps run before the first unlock, when credential storage is unreadable. */
    fun whenUnlocked(
        context: Context,
        unlocked: () -> Boolean = { UserManagerCompat.isUserUnlocked(context) },
        listen: (() -> Unit) -> Unit = { onUnlock -> listenForUnlock(context, onUnlock) },
        block: () -> Unit,
    ) = run("start") { if (unlocked()) block() else listen { run("start", block) } }

    // Only reached when the user is locked, which needs API 24.
    @SuppressLint("InlinedApi")
    private fun listenForUnlock(context: Context, onUnlock: () -> Unit) {
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(received: Context, intent: Intent) {
                    context.unregisterReceiver(this)
                    onUnlock()
                }
            },
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
        )
    }
}
