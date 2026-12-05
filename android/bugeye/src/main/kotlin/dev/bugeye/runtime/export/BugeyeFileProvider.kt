package dev.bugeye.runtime.export

import androidx.core.content.FileProvider

/**
 * Bugeye's own provider class. Declaring `androidx.core.content.FileProvider` directly would clash
 * in the manifest merger with a host app that declares one too (the merge key is the class name).
 */
internal class BugeyeFileProvider : FileProvider()
