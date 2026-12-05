package dev.bugeye.runtime.export

import dev.bugeye.runtime.BuildConfig

/** Facts about this build of Bugeye that exports record. */
internal object BugeyeBuild {
    /** `VERSION_NAME` without `-SNAPSHOT`, generated into [BuildConfig] by the build. */
    const val VERSION: String = BuildConfig.BUGEYE_VERSION
}
