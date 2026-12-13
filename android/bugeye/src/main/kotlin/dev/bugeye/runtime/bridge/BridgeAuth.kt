package dev.bugeye.runtime.bridge

import android.os.SystemClock
import dev.bugeye.runtime.persist.Base64Codec
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The bearer token, kept in the Bugeye directory with owner-only access. Made on first use. */
internal class BridgeToken(private val file: File, private val random: SecureRandom = SecureRandom()) {

    @Volatile private var cached: String? = null

    /** Reads the saved token, or makes and saves one. Off the main thread: it touches the disk. */
    @Synchronized
    fun current(): String {
        cached?.let { return it }
        val saved = runCatching { file.readText().trim() }.getOrNull()
        val token = saved?.takeIf { LOOKS_RIGHT.matches(it) } ?: make()
        cached = token
        return token
    }

    @Synchronized
    fun regenerate(): String = make().also { cached = it }

    /** Compares in constant time, whatever the length of [presented]. */
    fun accepts(presented: String): Boolean = ConstantTime.equals(presented, current())

    /** Lower-case hex HMAC-SHA256 of the nonce text, keyed with the token, which proves the token is held. */
    fun proof(nonce: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(current().toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(nonce.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun make(): String {
        val bytes = ByteArray(BYTES).also(random::nextBytes)
        val token = Base64Codec.encode(bytes).replace('+', '-').replace('/', '_').trimEnd('=')
        // A new file each time, so a looser mode on an old one never carries over.
        val temp = File(file.parentFile, file.name + ".tmp")
        file.parentFile?.mkdirs()
        temp.delete()
        temp.createNewFile()
        temp.setReadable(false, false)
        temp.setWritable(false, false)
        temp.setReadable(true, true)
        temp.setWritable(true, true)
        temp.writeText(token)
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("could not save the bridge token")
        }
        return token
    }

    companion object {
        const val FILE_NAME = "bridge-token"
        const val BYTES = 32
        private val LOOKS_RIGHT = Regex("^[A-Za-z0-9_-]{43}$")
    }
}

internal object ConstantTime {
    /** Hashes both sides first, so neither the content nor the length of the secret shows in the timing. */
    fun equals(a: String, b: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val left = digest.digest(a.toByteArray(Charsets.UTF_8))
        val right = digest.digest(b.toByteArray(Charsets.UTF_8))
        return MessageDigest.isEqual(left, right)
    }
}

/** Time that only moves forward, so changing the phone's date cannot stretch or end a timer. */
internal object Monotonic {
    fun now(): Long = SystemClock.elapsedRealtime()
}

/** Who has called lately. A client counts as connected for [IDLE_MS] after its last request. */
internal class BridgeClients(private val clock: () -> Long = Monotonic::now) {

    private val lock = Any()
    private val lastSeen = LinkedHashMap<String, Long>()

    /** Bumps on every call and every clear, so a screen knows when to look again. */
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** False when this is a sixth client while five are active. */
    fun touch(name: String): Boolean = synchronized(lock) {
        val now = clock()
        lastSeen.entries.removeAll { now - it.value > IDLE_MS }
        if (name !in lastSeen && lastSeen.size >= MAX_CLIENTS) return false
        lastSeen[name] = now
        _changes.value++
        true
    }

    fun active(): List<String> = synchronized(lock) {
        val now = clock()
        lastSeen.entries.removeAll { now - it.value > IDLE_MS }
        lastSeen.keys.toList()
    }

    fun clear() = synchronized(lock) {
        lastSeen.clear()
        _changes.value++
    }

    companion object {
        const val MAX_CLIENTS = 5
        const val IDLE_MS = 30_000L

        const val NAME_HEADER = "x-bugeye-client"
        const val MAX_NAME = 40
        const val UNNAMED = "AI agent"

        /** Cut to 40 characters, control characters dropped, since it is shown in a prompt. */
        fun nameOf(header: String?): String {
            val cleaned = header.orEmpty().filter { it >= ' ' && it != '\u007f' }.trim().take(MAX_NAME).trim()
            return cleaned.ifEmpty { UNNAMED }
        }
    }
}
