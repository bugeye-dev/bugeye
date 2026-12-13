package dev.bugeye.runtime.bridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One approval covers every write until the app restarts, the bridge is turned off, the token is replaced,
 * or [TTL_MS] passes on a monotonic clock. It lives in memory only, so a restart always asks again.
 */
internal class BridgeApproval(
    private val clock: () -> Long = Monotonic::now,
    /** Asked to show the prompt; called once per request for approval, on a server worker. */
    private val onPrompt: (client: String) -> Unit = {},
) {
    private val lock = Any()
    private var approvedAt: Long? = null
    private var deniedAt: Long? = null

    /** The client the on-device prompt is asking about, or null. */
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun isApproved(): Boolean = synchronized(lock) {
        val at = approvedAt ?: return false
        if (clock() - at >= TTL_MS) approvedAt = null
        approvedAt != null
    }

    /** True when writes may go ahead. Otherwise makes sure the prompt is up, unless it was just refused. */
    fun check(client: String): Boolean {
        if (isApproved()) return true
        val ask = synchronized(lock) {
            val recentlyDenied = deniedAt?.let { clock() - it < DENIED_QUIET_MS } == true
            if (_pending.value == null && !recentlyDenied) {
                _pending.value = client
                true
            } else {
                false
            }
        }
        if (ask) runCatching { onPrompt(client) }
        return false
    }

    fun approve() = synchronized(lock) {
        if (_pending.value == null) return
        approvedAt = clock()
        deniedAt = null
        _pending.value = null
    }

    fun deny() = synchronized(lock) {
        if (_pending.value == null) return
        deniedAt = clock()
        _pending.value = null
    }

    fun reset() = synchronized(lock) {
        approvedAt = null
        deniedAt = null
        _pending.value = null
    }

    companion object {
        const val TTL_MS = 60L * 60 * 1000

        /** After "Don't allow", the same agent is not nagged again at once. */
        const val DENIED_QUIET_MS = 10_000L
    }
}
