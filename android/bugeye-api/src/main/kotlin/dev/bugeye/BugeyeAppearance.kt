package dev.bugeye

/** Whether Bugeye draws light or dark. The sun/moon button on Bugeye's home overrides it until reset. */
public enum class BugeyeAppearance {
    /** Follows the app's resolved light or dark mode. Set it only if the app supports dark mode. */
    Auto,

    /** Always light. The default. */
    Light,

    /** Always dark. Set this for a dark-only app. */
    Dark,
}
