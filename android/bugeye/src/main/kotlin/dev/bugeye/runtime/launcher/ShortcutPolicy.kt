package dev.bugeye.runtime.launcher

/** What to do with the Bugeye launcher shortcut, given the shortcuts the app already has. */
internal enum class ShortcutDecision { PUSH, SKIP }

/** The rule for adding the shortcut without ever displacing one of the host app's own. */
internal object ShortcutPolicy {

    const val SHORTCUT_ID = "dev.bugeye.open"

    /**
     * Pushing a new dynamic shortcut into a full set evicts the least recently used one. Bugeye
     * must not do that to the host app, so it only pushes when it already owns a slot (an update
     * in place) or a slot is free.
     *
     * @param existingIds ids of the app's current dynamic shortcuts
     * @param maxCount the platform limit for dynamic shortcuts; zero or less means unknown
     */
    fun decide(existingIds: Collection<String>, maxCount: Int): ShortcutDecision = when {
        maxCount <= 0 -> ShortcutDecision.SKIP
        SHORTCUT_ID in existingIds -> ShortcutDecision.PUSH
        existingIds.size >= maxCount -> ShortcutDecision.SKIP
        else -> ShortcutDecision.PUSH
    }
}
