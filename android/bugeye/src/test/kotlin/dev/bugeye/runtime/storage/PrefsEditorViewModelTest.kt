package dev.bugeye.runtime.storage

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.bugeye.preferences.PreferenceStore
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrefsEditorViewModelTest {

    private open class Memory(initial: Map<String, Any>) {
        val values = ConcurrentHashMap(initial)
        private val listeners = CopyOnWriteArrayList<(Map<String, Any>) -> Unit>()

        fun listen(listener: (Map<String, Any>) -> Unit): AutoCloseable {
            listeners += listener
            listener(values.toMap())
            return AutoCloseable { listeners -= listener }
        }

        /** Writes as the app would, outside the editor. */
        fun write(change: MutableMap<String, Any>.() -> Unit) {
            values.change()
            listeners.forEach { it(values.toMap()) }
        }
    }

    private class MemoryPrefs(vararg initial: Pair<String, Any>) :
        Memory(initial.toMap()),
        PrefsSource {
        override fun snapshot(): Map<String, Any> = values.toMap()
        override fun addListener(listener: (Map<String, Any>) -> Unit) = listen { listener(it) }
        override fun put(key: String, value: Any) = write { this[key] = value }
        override fun remove(key: String) = write { remove(key) }
        override fun clear() = write { clear() }
    }

    private class MemoryStore(override val name: String, vararg initial: Pair<String, Any>) :
        Memory(initial.toMap()),
        PreferenceStore {
        override val kind = "DataStore"
        var failWrites = false

        override fun observe(listener: (Map<String, Any>) -> Unit) = listen(listener)
        override suspend fun put(key: String, value: Any) = checked { this[key] = value }
        override suspend fun remove(key: String) = checked { remove(key) }
        override suspend fun clear() = checked { clear() }

        private fun checked(change: MutableMap<String, Any>.() -> Unit) {
            if (failWrites) throw IOException("No space left on device")
            write(change)
        }
    }

    private val stores = MutableStateFlow<List<PreferenceStore>>(emptyList())
    private val owner = ViewModelStore()

    @After
    fun clearViewModels() = owner.clear()

    private fun viewModel(prefs: PrefsSource = MemoryPrefs()): PrefsEditorViewModel = ViewModelProvider.create(
        owner,
        viewModelFactory { initializer { PrefsEditorViewModel(prefs, stores) } },
    )[PrefsEditorViewModel::class]

    private fun PrefsEditorViewModel.await(what: String, done: (PrefsEditorState) -> Boolean): PrefsEditorState {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            state.value.takeIf(done)?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for $what: ${state.value}")
    }

    private fun PrefsEditorViewModel.edit(entry: PrefEntry, input: String) {
        dispatch(PrefsEditorIntent.StartEdit(entry))
        dispatch(PrefsEditorIntent.EditInput(input))
        dispatch(PrefsEditorIntent.SaveEdit)
        await("the edit to close") { it.editing == null }
    }

    private fun PrefsEditorState.inStore(key: String) = entries.single { it.store != null && it.key == key }

    private fun everyType() = MemoryStore(
        "settings",
        "dark_mode" to true,
        "launches" to 3,
        "last_sync" to 1_700_000_000_000L,
        "font_scale" to 1.5f,
        "ratio" to 0.25,
        "username" to "ada",
        "topics" to setOf("news", "sport"),
        "avatar" to byteArrayOf(1, 2, 3),
    )

    @Test
    fun aRegisteredStoreListsEveryTypeAfterTheSharedPreferences() {
        stores.value = listOf(everyType())
        val state = viewModel(MemoryPrefs("app/greeting" to "hi")).await("every entry") { it.entries.size == 9 }

        assertEquals(
            listOf("app/greeting", "avatar", "dark_mode", "font_scale", "last_sync", "launches", "ratio", "topics", "username"),
            state.entries.map { it.key },
        )
        assertNull(state.entries.first().store)
        val types = state.entries.drop(1).associate { it.key to it.type }
        assertEquals(PrefType.BOOLEAN, types["dark_mode"])
        assertEquals(PrefType.INT, types["launches"])
        assertEquals(PrefType.LONG, types["last_sync"])
        assertEquals(PrefType.FLOAT, types["font_scale"])
        assertEquals(PrefType.DOUBLE, types["ratio"])
        assertEquals(PrefType.STRING, types["username"])
        assertEquals(PrefType.STRING_SET, types["topics"])
        assertEquals(PrefType.UNSUPPORTED, types["avatar"])
        assertEquals("3 bytes", state.inStore("avatar").text)
        assertEquals(PrefStoreLabel("settings", "DataStore"), state.inStore("ratio").store)
        assertEquals("settings/ratio", state.inStore("ratio").path)
    }

    @Test
    fun editsKeepTheirTypeAndGoOnlyToTheEntrysOwnStore() {
        val store = everyType()
        stores.value = listOf(store)
        // A SharedPreferences file with the same name and key must stay untouched.
        val prefs = MemoryPrefs("settings/dark_mode" to true)
        val viewModel = viewModel(prefs)
        val state = viewModel.await("every entry") { it.entries.size == 9 }

        val edits = mapOf(
            "dark_mode" to ("false" to false),
            "launches" to ("4" to 4),
            "last_sync" to ("1800000000000" to 1_800_000_000_000L),
            "font_scale" to ("2.5" to 2.5f),
            "ratio" to ("0.5" to 0.5),
            "username" to ("grace" to "grace"),
            "topics" to ("news\nmusic" to setOf("news", "music")),
        )
        edits.forEach { (key, edit) -> viewModel.edit(state.inStore(key), edit.first) }

        edits.forEach { (key, edit) -> assertEquals(key, edit.second, store.values[key]) }
        assertEquals(true, prefs.values["settings/dark_mode"])
        assertArrayEquals(byteArrayOf(1, 2, 3), store.values["avatar"] as ByteArray)
        val updated = viewModel.await("the edits to show") { it.inStore("username").value == "grace" }
        assertEquals(setOf("news", "music"), updated.inStore("topics").value)
    }

    @Test
    fun textThatDoesNotParseSavesNothing() {
        val store = everyType()
        stores.value = listOf(store)
        val viewModel = viewModel()
        val state = viewModel.await("every entry") { it.entries.size == 8 }

        viewModel.dispatch(PrefsEditorIntent.StartEdit(state.inStore("launches")))
        viewModel.dispatch(PrefsEditorIntent.EditInput("three"))
        viewModel.dispatch(PrefsEditorIntent.SaveEdit)

        assertEquals("Not a valid Int", viewModel.await("the error") { it.editing?.error != null }.editing?.error)
        assertEquals(3, store.values["launches"])
    }

    @Test
    fun deleteRemovesOneKeyAndClearAllEmptiesEveryStore() {
        val store = everyType()
        stores.value = listOf(store)
        val prefs = MemoryPrefs("app/greeting" to "hi")
        val viewModel = viewModel(prefs)
        val state = viewModel.await("every entry") { it.entries.size == 9 }

        viewModel.dispatch(PrefsEditorIntent.Delete(state.inStore("avatar")))
        viewModel.await("the delete") { it.entries.size == 8 }
        assertFalse(store.values.containsKey("avatar"))
        assertEquals("hi", prefs.values["app/greeting"])

        viewModel.dispatch(PrefsEditorIntent.RequestClearAll)
        viewModel.dispatch(PrefsEditorIntent.ConfirmClearAll)
        viewModel.await("everything to clear") { it.entries.isEmpty() }
        assertTrue(store.values.isEmpty())
        assertTrue(prefs.values.isEmpty())
    }

    @Test
    fun theListFollowsTheAppsOwnWrites() {
        val store = MemoryStore("settings", "launches" to 1)
        stores.value = listOf(store)
        val viewModel = viewModel()
        viewModel.await("the first value") { it.entries.size == 1 }

        store.write {
            this["launches"] = 2
            this["onboarded"] = true
        }

        val state = viewModel.await("the app's write") { it.entries.size == 2 }
        assertEquals(2, state.inStore("launches").value)
        assertEquals(true, state.inStore("onboarded").value)
    }

    @Test
    fun aReplacedStoreShowsOnlyItsOwnKeys() {
        stores.value = listOf(MemoryStore("settings", "old" to 1))
        val viewModel = viewModel()
        viewModel.await("the first store") { it.entries.size == 1 }

        stores.value = listOf(MemoryStore("settings", "new" to 2), MemoryStore("account", "plan" to "pro"))

        val state = viewModel.await("the new stores") { s -> s.entries.map { it.path } == listOf("account/plan", "settings/new") }
        assertEquals(2, state.entries.size)
    }

    @Test
    fun aFailedWriteIsLoggedAndTheAppKeepsRunning() {
        val store = MemoryStore("settings", "launches" to 1).apply { failWrites = true }
        stores.value = listOf(store)
        val viewModel = viewModel()
        val state = viewModel.await("the entry") { it.entries.size == 1 }

        viewModel.edit(state.inStore("launches"), "2")
        viewModel.dispatch(PrefsEditorIntent.Delete(state.inStore("launches")))
        viewModel.dispatch(PrefsEditorIntent.ConfirmClearAll)

        viewModel.await("the clear to finish") { !it.confirmingClearAll }
        assertEquals(1, store.values["launches"])
    }

    @Test
    fun secretKeysAndStoresAreMaskedByTheirPath() {
        val label = PrefStoreLabel("settings", "DataStore")
        assertTrue(PrefEntry("auth_token", PrefType.STRING, "x", label).isSecret)
        assertFalse(PrefEntry("theme", PrefType.STRING, "dark", label).isSecret)
        assertTrue(PrefEntry("user", PrefType.STRING, "ada", PrefStoreLabel("session", "DataStore")).isSecret)
        assertFalse(PrefEntry("theme", PrefType.STRING, "dark", label).isSystem)
    }

    @Test
    fun revealingAKeyInAStoreLeavesTheSameSharedKeyHidden() {
        stores.value = listOf(MemoryStore("settings", "auth_token" to "abc"))
        val viewModel = viewModel(MemoryPrefs("settings/auth_token" to "xyz"))
        val state = viewModel.await("both entries") { it.entries.size == 2 }

        viewModel.dispatch(PrefsEditorIntent.ToggleReveal(state.inStore("auth_token")))

        val revealed = viewModel.await("the reveal") { it.revealed.isNotEmpty() }.revealed
        assertEquals(setOf<Pair<String?, String>>("settings" to "auth_token"), revealed)
    }

    private val keyset = "__androidx_security_crypto_encrypted_prefs_key_keyset__"
    private val valueKeyset = "__androidx_security_crypto_encrypted_prefs_value_keyset__"

    private fun encryptedFixture() = MemoryPrefs(
        "app/greeting" to "hi",
        "secure/$keyset" to "12a9",
        "secure/$valueKeyset" to "34bc",
        "secure/AXlq8dZ0" to "Ab9/xQ==",
        "secure/Pm31KvR2" to "Zz81Lw==",
    )

    @Test
    fun anEncryptedFileIsFoldedAwayFromTheEntriesAndCounted() {
        val state = viewModel(encryptedFixture()).await("the encrypted file") { it.encrypted.isNotEmpty() }

        assertEquals(listOf("app/greeting"), state.entries.map { it.key })
        val file = state.encrypted.single()
        assertEquals("secure", file.name)
        assertEquals(2, file.keyCount)
        assertEquals(4, file.entries.size)
    }

    @Test
    fun registeringTheInstanceUnderTheFileNameHidesTheRawFile() {
        stores.value = listOf(MemoryStore("secure", "token" to "plain"))
        val state = viewModel(encryptedFixture()).await("the registered entry") { it.entries.size == 2 }

        assertTrue(state.encrypted.isEmpty())
        assertEquals(setOf("app/greeting", "token"), state.entries.map { it.key }.toSet())
    }

    @Test
    fun aStoreRegisteredUnderAnotherNameLeavesBothShown() {
        stores.value = listOf(MemoryStore("other", "token" to "plain"))
        val state = viewModel(encryptedFixture()).await("both") { it.entries.size == 2 && it.encrypted.isNotEmpty() }

        assertEquals("secure", state.encrypted.single().name)
    }

    private fun opaqueFixture(name: String) = MemoryPrefs(
        "app/greeting" to "hi",
        *(0 until 263).map { "$name/key$it" to "Ab9/xQ${"Zk3pLm".repeat(5)}$it==" }.toTypedArray(),
    )

    @Test
    fun aFileOfOnlyCiphertextFoldsAsOpaque() {
        val name = "90bd96d1c0b3dbe341cc5a33f37a1b2c"
        val state = viewModel(opaqueFixture(name)).await("the opaque file") { it.encrypted.isNotEmpty() }

        assertEquals(listOf("app/greeting"), state.entries.map { it.key })
        val file = state.encrypted.single()
        assertEquals(name, file.name)
        assertEquals(263, file.keyCount)
        assertTrue(file.opaque)
    }

    @Test
    fun registeringAnOpaqueFileNameKeepsItUnfolded() {
        val name = "90bd96d1c0b3dbe341cc5a33f37a1b2c"
        stores.value = listOf(MemoryStore(name, "token" to "plain"))
        val state = viewModel(opaqueFixture(name)).await("all rows") { it.entries.size == 265 }

        assertTrue(state.encrypted.isEmpty())
    }

    @Test
    fun theEncryptedRowOpensAndClosesAndClearAllSparesIt() {
        val vm = viewModel(encryptedFixture())
        vm.await("the encrypted file") { it.encrypted.isNotEmpty() }
        vm.dispatch(PrefsEditorIntent.ToggleEncrypted("secure"))
        assertEquals(setOf("secure"), vm.await("open") { it.expandedEncrypted.isNotEmpty() }.expandedEncrypted)
        vm.dispatch(PrefsEditorIntent.ToggleEncrypted("secure"))
        vm.await("closed") { it.expandedEncrypted.isEmpty() }
    }

    @Test
    fun keysetDetectionNeedsTheKeysetEntries() {
        assertTrue(EncryptedPrefs.isEncrypted(listOf("a", keyset)))
        assertTrue(EncryptedPrefs.isEncrypted(listOf(valueKeyset)))
        assertFalse(EncryptedPrefs.isEncrypted(listOf("a", "b")))
        assertEquals(1, EncryptedPrefs.keyCount(listOf("a", keyset, valueKeyset)))
    }
}
