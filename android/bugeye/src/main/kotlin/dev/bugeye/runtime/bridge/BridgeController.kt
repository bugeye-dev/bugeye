package dev.bugeye.runtime.bridge

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.bugeye.runtime.persist.BugeyeStorage
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the user's choice is kept; null until they have made one, so the config default applies. */
internal interface BridgeSwitch {
    var chosen: Boolean?
}

internal class SharedBridgeSwitch(private val prefs: SharedPreferences) : BridgeSwitch {
    override var chosen: Boolean?
        get() = if (prefs.contains(KEY)) prefs.getBoolean(KEY, false) else null
        set(value) = prefs.edit { if (value == null) remove(KEY) else putBoolean(KEY, value) }

    private companion object {
        const val KEY = "ai_bridge"
    }
}

/**
 * Owns the server. Off unless the user switched it on, or the app's config asked for it and the user has not said no.
 * Only the hub makes one, and the hub exists only where Bugeye runs, so a refused build never opens a port.
 */
internal class BridgeController(
    directory: File,
    private val switch: BridgeSwitch,
    private val configDefault: () -> Boolean,
    private val sources: BridgeSources,
    clock: () -> Long = System::currentTimeMillis,
    monotonic: () -> Long = Monotonic::now,
    onApprovalNeeded: (client: String) -> Unit = {},
    private val serverFactory: (handler: (BridgeRequest) -> BridgeResponse) -> BridgeServer = { BridgeServer(it) },
) {
    val token = BridgeToken(File(directory, BridgeToken.FILE_NAME))
    val clients = BridgeClients(monotonic)

    val approval = BridgeApproval(monotonic, onApprovalNeeded)
    val audit = BridgeAudit(File(directory, AUDIT_FILE), clock)

    private val service =
        BridgeService(sources, token, clients, approval, audit, isOn = { _enabled.value }, port = { _port.value })
    private val server = serverFactory(service::handle)

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** The port in use, or null while off or when every port was taken. */
    private val _port = MutableStateFlow<Int?>(null)
    val port: StateFlow<Int?> = _port.asStateFlow()

    /** Null until the token is read, and while off. */
    private val _tokenText = MutableStateFlow<String?>(null)
    val tokenText: StateFlow<String?> = _tokenText.asStateFlow()

    /** Hub start and every config change. */
    fun refresh() {
        val wanted = switch.chosen ?: configDefault()
        if (wanted == _enabled.value) return
        _enabled.value = wanted
        BugeyeStorage.post { if (_enabled.value) open() else close() }
    }

    fun setEnabled(on: Boolean) {
        switch.chosen = on
        refresh()
    }

    /** A new token ends every connection that used the old one. */
    fun regenerateToken() {
        BugeyeStorage.post {
            if (!_enabled.value) return@post
            _tokenText.value = token.regenerate()
            clients.clear()
            approval.reset()
        }
    }

    /** Restores what the agent changed. Off the main thread. */
    fun revertAll(): Int = audit.revertAll(sources.flags, sources.mocks)

    private companion object {
        const val AUDIT_FILE = "bridge-audit.json"
    }

    private fun open() {
        val text = runCatching { token.current() }.getOrNull()
        if (text == null) {
            _enabled.value = false
            return
        }
        _tokenText.value = text
        _port.value = server.start()
    }

    private fun close() {
        server.stop()
        clients.clear()
        approval.reset()
        _port.value = null
        _tokenText.value = null
    }
}
