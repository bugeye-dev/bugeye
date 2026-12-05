package dev.bugeye.runtime.export

import androidx.core.content.FileProvider

/** A host that declares its own FileProvider would clash with it in the manifest merger. */
internal class BugeyeFileProvider : FileProvider()
