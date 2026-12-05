package dev.bugeye.runtime.launcher

import android.content.pm.ApplicationInfo

internal object ReleaseGuard {

    /** Manifest meta-data that lets a non-debuggable build, such as a QA variant, run Bugeye. */
    const val ALLOW_IN_RELEASE_KEY = "dev.bugeye.allowInReleaseBuilds"

    fun isAllowed(applicationFlags: Int, allowInRelease: Boolean?): Boolean =
        applicationFlags and ApplicationInfo.FLAG_DEBUGGABLE != 0 || allowInRelease == true
}
