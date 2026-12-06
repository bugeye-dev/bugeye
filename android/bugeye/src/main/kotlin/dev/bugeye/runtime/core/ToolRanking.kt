package dev.bugeye.runtime.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind

/** The tools on the home screen, in their default order. */
internal enum class Tool(val id: String, val title: String, val symbol: Symbol, val tone: ToneKind) {
    NETWORK("network", "Network", Symbol.Language, ToneKind.Violet),
    MOCKS("mocks", "Mock rules", Symbol.Rule, ToneKind.Amber),
    ACTIVITY("activity", "Activity", Symbol.Analytics, ToneKind.Blue),
    WEB_TRAIL("web_trail", "WebView history", Symbol.Web, ToneKind.Blue),
    LINKS("links", "Links", Symbol.Link, ToneKind.Accent),
    LAUNCH_STATS("launch_stats", "Launch stats", Symbol.Speed, ToneKind.Green),
    PERF("performance", "Performance", Symbol.Memory, ToneKind.Danger),
    FLAGS("flags", "Flags", Symbol.Flag, ToneKind.Green),
    PREFS("prefs", "Preferences", Symbol.Storage, ToneKind.Violet),
    CONNECTIVITY("connectivity", "Connectivity", Symbol.NetworkCheck, ToneKind.Blue),
    SHARE("share", "Share session", Symbol.IosShare, ToneKind.Accent),
    ;

    companion object {
        fun byId(id: String): Tool? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Which four tools get the large tiles. Until the tools have been opened [THRESHOLD] times the
 * defaults stay; after that the most opened win, and a newcomer only displaces a tile when it
 * leads the weakest one by [GAIN], so tiles don't trade places over a single open.
 */
internal object ToolRanking {
    const val THRESHOLD = 20
    const val TILES = 4

    /** A challenger needs at least 120 % of the weakest tile's opens. */
    private const val GAIN_NUMERATOR = 6
    private const val GAIN_DENOMINATOR = 5

    val defaultTiles: List<Tool> = listOf(Tool.NETWORK, Tool.MOCKS, Tool.ACTIVITY, Tool.PREFS)

    /** [previous] is the last ranking that was saved, or null if the tools never passed the threshold. */
    fun rank(counts: Map<Tool, Int>, previous: List<Tool>?): List<Tool> {
        if (counts.values.sum() < THRESHOLD) return defaultTiles
        val byOpens = Tool.entries.sortedWith(compareByDescending<Tool> { counts[it] ?: 0 }.thenBy { it.ordinal })
        if (previous == null || previous.size != TILES || previous.toSet().size != TILES) return byOpens.take(TILES)
        val tiles = previous.toMutableList()
        for (challenger in byOpens) {
            if (challenger in tiles) continue
            val weakest = tiles.minWith(compareBy<Tool> { counts[it] ?: 0 }.thenByDescending { it.ordinal })
            val c = counts[challenger] ?: 0
            val w = counts[weakest] ?: 0
            if (c > w && c * GAIN_DENOMINATOR >= w * GAIN_NUMERATOR) tiles[tiles.indexOf(weakest)] = challenger
        }
        return tiles
    }

    /** Everything that has no tile, in default order. */
    fun more(tiles: List<Tool>): List<Tool> = Tool.entries.filter { it !in tiles }
}

/** Open counts and the saved ranking, kept per device. */
internal class ToolUsage(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    fun counts(): Map<Tool, Int> = Tool.entries.associateWith { prefs.getInt(KEY_OPEN + it.id, 0) }

    fun recordOpen(tool: Tool) {
        prefs.edit { putInt(KEY_OPEN + tool.id, counts().getValue(tool) + 1) }
    }

    /** Ranks and saves the result. Call once as the panel opens, never while it is showing. */
    fun rankOnOpen(): List<Tool> {
        val saved = prefs.getString(KEY_RANKED, null)?.split(',')?.mapNotNull(Tool::byId)
        val ranked = ToolRanking.rank(counts(), saved)
        if (counts().values.sum() >= ToolRanking.THRESHOLD) {
            prefs.edit { putString(KEY_RANKED, ranked.joinToString(",") { it.id }) }
        }
        return ranked
    }

    private companion object {
        const val FILE = "bugeye_ui"
        const val KEY_OPEN = "open_"
        const val KEY_RANKED = "ranked"
    }
}
