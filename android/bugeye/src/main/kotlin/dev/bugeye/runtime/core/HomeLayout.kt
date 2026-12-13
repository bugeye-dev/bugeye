package dev.bugeye.runtime.core

import android.content.Context
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LoadGate
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecFormatException
import dev.bugeye.runtime.persist.StorageDir
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The user's saved Home order and hidden boxes, as ids. See "Home layout" in spec/README.md. */
internal class HomeLayout(val order: List<String> = emptyList(), val hidden: Set<String> = emptySet()) {

    val isDefault: Boolean get() = order.isEmpty() && hidden.isEmpty()

    /** [defaults] in the user's order, minus hidden ones. Unknown ids are dropped; new ones come last. */
    fun arrange(defaults: List<String>): Arranged {
        val known = defaults.toSet()
        val ordered = LinkedHashSet<String>()
        order.filterTo(ordered) { it in known }
        ordered += defaults
        val (gone, shown) = ordered.partition { it in hidden }
        return Arranged(shown, gone)
    }

    class Arranged(val shown: List<String>, val hidden: List<String>)

    companion object {
        const val FILE_NAME = "home-layout.json"
        const val SECTION_PREFIX = "section:"

        fun sectionId(title: String): String = SECTION_PREFIX + title

        fun toJson(layout: HomeLayout): JSONObject = JSONObject()
            .put("order", JSONArray(layout.order))
            .put("hidden", JSONArray(layout.hidden.toList()))

        /** Throws for a file that does not match the schema, so the reader sets it aside. */
        fun parse(root: JSONObject): HomeLayout {
            fun ids(key: String): List<String> {
                val array = root.optJSONArray(key) ?: throw SpecFormatException("$key is not an array")
                return List(array.length()) {
                    (array.get(it) as? String)?.takeIf(String::isNotEmpty)
                        ?: throw SpecFormatException("$key holds a bad id")
                }
            }
            return HomeLayout(ids("order").distinct(), ids("hidden").toSet())
        }
    }
}

/** `home-layout.json`, loaded once and replaced only when the user taps Done or Reset. */
internal class HomeLayoutStore(private val dir: StorageDir) {
    constructor(context: Context) : this(StorageDir(context))

    private val file: SpecFile by lazy {
        SpecFile(dir.file(HomeLayout.FILE_NAME), format = "", enveloped = false)
    }
    private val gate = LoadGate()
    private val state = MutableStateFlow(HomeLayout())
    private var skippedNewer = false

    val layout: StateFlow<HomeLayout> = state.asStateFlow()

    init {
        BugeyeStorage.post { load() }
    }

    /** Waits briefly for the first load, so Home does not flash the default order. */
    fun current(): HomeLayout {
        gate.await()
        return state.value
    }

    fun save(layout: HomeLayout) {
        state.value = layout
        BugeyeStorage.post {
            // The user chose this layout, so it may replace a file this build only skipped.
            if (skippedNewer) file.allowOverwrite()
            if (layout.isDefault) file.remove() else file.writeDocument(HomeLayout.toJson(layout))
            skippedNewer = false
        }
    }

    fun reset() = save(HomeLayout())

    private fun load() {
        try {
            file.guardedLoad {
                when (val read = file.readDocument { root, _ -> HomeLayout.parse(root) }) {
                    is SpecFile.DocumentRead.Loaded -> state.value = read.value
                    SpecFile.DocumentRead.NewerVersion -> skippedNewer = true
                    else -> Unit
                }
            }
        } finally {
            gate.open()
        }
    }
}
