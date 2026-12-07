package dev.bugeye

/** Whether Bugeye draws light or dark. The sun/moon button on Bugeye's home overrides it until reset. */
public enum class BugeyeAppearance {
    /** Follows the app's resolved light or dark mode. */
    Auto,

    /** Always light. Set this for a light-only app. */
    Light,

    /** Always dark. Set this for a dark-only app. */
    Dark,
}
