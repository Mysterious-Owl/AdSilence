package com.adsilence

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors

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

/** Downloads the filter lists and compiles them into one [Blocklist]. */
object ListUpdater {
    private const val UBLOCK = "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters"
    private const val UBLOCK_CDN = "https://ublockorigin.github.io/uAssets/thirdparties"
    private const val HAGEZI = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock"
    private val FROM_BALANCED = Strength.BALANCED..Strength.MAXIMUM
    private const val MAX_BYTES = 40L * 1024 * 1024

    val SOURCES = listOf(
        Source("ublock-filters", R.string.src_ublock, R.string.src_ublock_detail, "$UBLOCK/filters.txt"),
        Source("ublock-badware", R.string.src_badware, R.string.src_badware_detail, "$UBLOCK/badware.txt"),
        Source("ublock-privacy", R.string.src_privacy, R.string.src_privacy_detail, "$UBLOCK/privacy.txt"),
        Source("ublock-quick-fixes", R.string.src_quick, R.string.src_quick_detail, "$UBLOCK/quick-fixes.txt"),
        Source("ublock-unbreak", R.string.src_unbreak, R.string.src_unbreak_detail, "$UBLOCK/unbreak.txt"),
        Source("easylist", R.string.src_easylist, R.string.src_easylist_detail, "$UBLOCK_CDN/easylist.txt"),
        Source("easyprivacy", R.string.src_easyprivacy, R.string.src_easyprivacy_detail, "$UBLOCK_CDN/easyprivacy.txt", FROM_BALANCED),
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

    /** Servers that offer encrypted DNS. Has its own switch instead of a place in [SOURCES]. */
    private val BYPASS = Source("hagezi-doh", R.string.src_doh, R.string.src_doh, "$HAGEZI/doh.txt")

    @Volatile var updating = false
        private set
    private var runAgain = false
    @Volatile var lastError: String? = null
        private set

    fun updateInBackground(context: Context) {
        val app = context.applicationContext
        if (claim()) Thread {
            runClaimed(app)
            if (hasMissingLists(app)) UpdateJob.fetchMissing(app) // tries again by itself
        }.start()
    }

    /** Compiles the lists already on the phone, without waiting for the network. */
    fun rebuildInBackground(context: Context) {
        val app = context.applicationContext
        if (claim()) Thread { runClaimed(app, offline = true) }.start()
    }

    /** Blocks until done. A request made during an update is folded into one extra run. */
    fun update(context: Context) {
        if (claim()) runClaimed(context)
    }

    /** True when an app update added a list, or a download failed. False before the first download. */
    fun hasMissingLists(context: Context) = hasSavedLists(context) &&
        enabledSources(Prefs(context)).any { !File(folder(context), "${it.id}.txt").exists() }

    fun sourcesFor(strength: Strength) = SOURCES.filter { strength in it.strengths }

    private fun enabledSources(prefs: Prefs): List<Source> {
        val disabled = prefs.disabledSources
        val lists = sourcesFor(prefs.strength).filter { it.id !in disabled }
        return if (prefs.blockDnsBypass) lists + BYPASS else lists
    }

    fun hasSavedLists(context: Context) = !folder(context).list().isNullOrEmpty()

    @Synchronized
    private fun claim(): Boolean {
        if (updating) {
            runAgain = true
            return false
        }
        updating = true
        return true
    }

    @Synchronized
    private fun release(): Boolean {
        val again = runAgain
        runAgain = false
        updating = again
        return !again
    }

    private fun runClaimed(context: Context, offline: Boolean = false) {
        val wasEmpty = Filter.size == 0
        val before = Prefs(context).compiledSources
        var useSaved = offline
        do {
            refreshLists(context, useSaved)
            useSaved = false
        } while (!release())
        // Android may have cached answers that the new choice of lists would decide differently.
        val chosenAnew = before != Prefs(context).compiledSources
        if (Filter.size > 0 && (wasEmpty || chosenAnew)) AdVpnService.restartIfRunning(context)
        QuickControls.refresh(context)
    }

    private fun folder(context: Context) = File(context.filesDir, "lists")

    /** On failure the previous blocklist stays active. */
    private fun refreshLists(context: Context, offline: Boolean) {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val prefs = Prefs(context)
            val dir = folder(context).apply { mkdirs() }
            val sources = enabledSources(prefs)
            val downloads = sources.map { s -> pool.submit(Callable { fetchWithIncludes(prefs, dir, s, offline) }) }

            val failed = ArrayList<String>()
            val results = downloads.map { it.get() }
            sources.zip(results).forEach { (source, result) ->
                if (!result.complete) failed += context.getString(source.title)
            }
            // Usually nothing changed since yesterday, and then there is nothing to compile.
            val ids = sources.map { it.id }.toSet()
            if (results.any { it.changed } || ids != prefs.compiledSources || Filter.size == 0) {
                val files = results.flatMap { it.files } + standIns(dir, sources)
                val parts = files.map { file ->
                    pool.submit(Callable {
                        Blocklist.Builder().also { part -> file.useLines { FilterParser.parse(it, part) } }
                    })
                }
                val list = Blocklist.Builder().also { all -> parts.forEach { all.addAll(it.get()) } }.build()
                if (list.size == 0 && failed.isNotEmpty()) {
                    lastError = context.getString(R.string.update_failed)
                    return
                }
                Filter.install(context, list)
                prefs.compiledSources = ids
            }
            if (failed.isEmpty() && !offline) prefs.lastUpdate = System.currentTimeMillis()
            lastError = if (failed.isEmpty()) null
            else context.getString(R.string.update_partial, failed.joinToString())
        } catch (e: Exception) {
            Log.w(TAG, "List update failed", e)
            lastError = context.getString(R.string.update_failed)
        } finally {
            pool.shutdownNow()
        }
    }

    /** Until the HaGeZi list of a newly chosen strength is here, the previous one keeps working. */
    private fun standIns(dir: File, sources: List<Source>): List<File> {
        val family = SOURCES.filter { it.url.startsWith(HAGEZI) }
        val wanted = sources.find { it in family } ?: return emptyList()
        fun file(s: Source) = File(dir, "${s.id}.txt")
        return if (file(wanted).exists()) emptyList() else family.map(::file).filter { it.exists() }
    }

    private class Fetched(val files: List<File>, val complete: Boolean, val changed: Boolean)

    private fun fetchWithIncludes(prefs: Prefs, dir: File, source: Source, offline: Boolean): Fetched {
        val files = ArrayList<File>()
        var complete = true
        var changed = false
        fun fetch(url: String, name: String): List<String> {
            val file = File(dir, name)
            try {
                if (!(offline && file.exists()) && fetchFile(prefs, url, file)) changed = true
            } catch (e: IOException) {
                Log.w(TAG, "Could not refresh $url", e)
                complete = false
            }
            if (!file.exists()) return emptyList()
            files += file // possibly the copy from an earlier download
            return file.useLines { FilterParser.parse(it, null) }
        }

        val base = source.url.substringBeforeLast('/')
        fetch(source.url, "${source.id}.txt")
            .filter { it.matches(Regex("""[A-Za-z0-9_-]+\.txt""")) } // same folder only
            .forEach { fetch("$base/$it", "${source.id}--$it") }
        return Fetched(files, complete, changed)
    }

    /** Returns whether the file is new or different. */
    private fun fetchFile(prefs: Prefs, url: String, target: File): Boolean {
        val etagKey = "etag:${target.name}"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (target.exists()) {
                prefs.raw.getString(etagKey, null)?.let { connection.setRequestProperty("If-None-Match", it) }
            }
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> return false
                HttpURLConnection.HTTP_OK -> Unit
                else -> throw IOException("HTTP $code")
            }
            val tmp = File(target.path + ".tmp")
            connection.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("List is too large")
                        output.write(buffer, 0, n)
                    }
                    if (total == 0L) throw IOException("List is empty")
                }
            }
            if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
            prefs.raw.edit().putString(etagKey, connection.getHeaderField("ETag")).apply()
            return true
        } finally {
            connection.disconnect()
        }
    }
}
