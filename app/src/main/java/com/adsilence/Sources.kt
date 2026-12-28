package com.adsilence

import java.io.File

/** How much is blocked. Each step uses larger lists, which break more apps and sites. */
enum class Strength(val title: Int, val detail: Int) {
    RELAXED(R.string.strength_relaxed, R.string.strength_relaxed_detail),
    BALANCED(R.string.strength_balanced, R.string.strength_balanced_detail),
    STRONG(R.string.strength_strong, R.string.strength_strong_detail),
    MAXIMUM(R.string.strength_maximum, R.string.strength_maximum_detail),
}

/** A list used at the [strengths] given. */
class Source(
    val id: String,
    val title: Int,
    val detail: Int,
    val url: String,
    val strengths: ClosedRange<Strength> = Strength.RELAXED..Strength.MAXIMUM,
)

/** Which filter lists exist and which of them apply. */
object Sources {
    private const val UBLOCK = "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters"
    private const val UBLOCK_CDN = "https://ublockorigin.github.io/uAssets/thirdparties"
    private const val HAGEZI = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock"
    private val FROM_BALANCED = Strength.BALANCED..Strength.MAXIMUM

    val ALL = listOf(
        Source("ublock-filters", R.string.src_ublock, R.string.src_ublock_detail, "$UBLOCK/filters.txt"),
        Source("ublock-badware", R.string.src_badware, R.string.src_badware_detail, "$UBLOCK/badware.txt"),
        Source("ublock-privacy", R.string.src_privacy, R.string.src_privacy_detail, "$UBLOCK/privacy.txt"),
        Source("ublock-quick-fixes", R.string.src_quick, R.string.src_quick_detail, "$UBLOCK/quick-fixes.txt"),
        Source("ublock-unbreak", R.string.src_unbreak, R.string.src_unbreak_detail, "$UBLOCK/unbreak.txt"),
        Source("easylist", R.string.src_easylist, R.string.src_easylist_detail, "$UBLOCK_CDN/easylist.txt"),
        Source(
            "easyprivacy", R.string.src_easyprivacy, R.string.src_easyprivacy_detail,
            "$UBLOCK_CDN/easyprivacy.txt", FROM_BALANCED,
        ),
        Source(
            "hagezi-light", R.string.src_hagezi, R.string.src_hagezi_detail,
            "$HAGEZI/light.txt", Strength.RELAXED..Strength.BALANCED,
        ),
        Source(
            "hagezi-pro", R.string.src_hagezi_pro, R.string.src_hagezi_pro_detail,
            "$HAGEZI/pro.txt", Strength.STRONG..Strength.STRONG,
        ),
        Source(
            "hagezi-pro-plus", R.string.src_hagezi_max, R.string.src_hagezi_max_detail,
            "$HAGEZI/pro.plus.txt", Strength.MAXIMUM..Strength.MAXIMUM,
        ),
        Source(
            "stevenblack", R.string.src_stevenblack, R.string.src_stevenblack_detail,
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts", FROM_BALANCED,
        ),
    )

    /** Servers that offer encrypted DNS. Has its own switch instead of a place in [ALL]. */
    private val BYPASS = Source("hagezi-doh", R.string.src_doh, R.string.src_doh, "$HAGEZI/doh.txt")

    fun at(strength: Strength) = ALL.filter { strength in it.strengths }

    fun enabled(prefs: Prefs): List<Source> {
        val disabled = prefs.disabledSources
        val lists = at(prefs.strength).filter { it.id !in disabled }
        return if (prefs.blockDnsBypass) lists + BYPASS else lists
    }

    private fun owns(source: Source, file: File) =
        file.name == "${source.id}.txt" || file.name.startsWith("${source.id}--")

    private fun files(dir: File) = dir.listFiles().orEmpty().toList()

    /** What [source] takes up, or all lists together. */
    fun bytes(dir: File, source: Source? = null) =
        files(dir).filter { source == null || owns(source, it) }.sumOf { it.length() }

    /** Whether [source] by itself blocks [site]. */
    fun blocks(dir: File, source: Source, site: String): Boolean {
        val list = Blocklist.Builder()
        for (file in files(dir)) if (owns(source, file)) file.useLines { FilterParser.parse(it, list) }
        return list.build().isBlocked(site)
    }

    /**
     * Downloads that nothing uses now. When not everything could be fetched ([complete]), leaves
     * the files of the lists in use alone.
     */
    fun unused(dir: File, used: List<File>, sources: List<Source>, complete: Boolean) =
        files(dir).filter { file -> file !in used && (complete || sources.none { owns(it, file) }) }

    /** Until the HaGeZi list of a newly chosen strength is here, the previous one keeps working. */
    fun standIns(dir: File, sources: List<Source>): List<File> {
        val family = ALL.filter { it.url.startsWith(HAGEZI) }
        val wanted = sources.find { it in family } ?: return emptyList()
        fun file(s: Source) = File(dir, "${s.id}.txt")
        return if (file(wanted).exists()) emptyList() else family.map(::file).filter { it.exists() }
    }
}
