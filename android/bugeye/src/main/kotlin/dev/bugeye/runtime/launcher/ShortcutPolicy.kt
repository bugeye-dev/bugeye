package dev.bugeye.runtime.launcher

internal enum class ShortcutDecision { PUSH, SKIP }

internal object ShortcutPolicy {

    const val SHORTCUT_ID = "dev.bugeye.open"

    /**
     * A full set evicts the least recently used shortcut, so push only to an owned or free slot.
     * The platform limit counts manifest (static) and dynamic shortcuts together.
     */
    fun decide(existingIds: Collection<String>, maxCount: Int, staticCount: Int = 0): ShortcutDecision = when {
        maxCount <= 0 -> ShortcutDecision.SKIP
        SHORTCUT_ID in existingIds -> ShortcutDecision.PUSH
        existingIds.size + staticCount >= maxCount -> ShortcutDecision.SKIP
        else -> ShortcutDecision.PUSH
    }
}
