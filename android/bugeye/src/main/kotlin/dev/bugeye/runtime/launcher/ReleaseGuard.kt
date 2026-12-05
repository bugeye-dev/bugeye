package dev.bugeye.runtime.launcher

import android.content.pm.ApplicationInfo

/** The decision that keeps the runtime out of builds that are not meant to carry it. */
internal object ReleaseGuard {

    /** Application meta-data that lets a non-debuggable build (for example a QA variant) run Bugeye. */
    const val ALLOW_IN_RELEASE_KEY = "dev.bugeye.allowInReleaseBuilds"

    /**
     * True when the runtime may start: the app is debuggable, or its manifest sets
     * [ALLOW_IN_RELEASE_KEY] to true.
     *
     * @param applicationFlags `ApplicationInfo.flags`
     * @param allowInRelease the meta-data value, or null when it is absent
     */
    fun isAllowed(applicationFlags: Int, allowInRelease: Boolean?): Boolean =
        applicationFlags and ApplicationInfo.FLAG_DEBUGGABLE != 0 || allowInRelease == true
}
