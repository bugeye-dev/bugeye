package dev.bugeye

/** Receives the keys of the enabled flags each time a flag is switched on or off. */
public fun interface FlagsListener {
    /** Called on the thread that toggled the flag, with every key that is now enabled. */
    public fun onFlagsChanged(enabledKeys: Set<String>)
}
