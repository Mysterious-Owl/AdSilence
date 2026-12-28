package com.adsilence

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Downloads the filter lists and compiles them into one [Blocklist]. */
object ListUpdater {
    @Volatile var updating = false
        private set
    private var runAgain = false
    @Volatile var lastError: String? = null
        private set

    /** With [fresh], also replaces the lists that have not changed. */
    fun updateInBackground(context: Context, fresh: Boolean = false) {
        val app = context.applicationContext
        if (claim()) Thread {
            runClaimed(app, fresh = fresh)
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
        Sources.enabled(Prefs(context)).any { !File(folder(context), "${it.id}.txt").exists() }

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

    private fun runClaimed(context: Context, offline: Boolean = false, fresh: Boolean = false) {
        val wasEmpty = Filter.size == 0
        if (wasEmpty) QuickControls.refresh(context) // the widget says that lists are on their way
        val before = Prefs(context).compiledSources
        var useSaved = offline
        var fetchAll = fresh
        do {
            refreshLists(context, useSaved, fetchAll)
            useSaved = false
            fetchAll = false
        } while (!release())
        // Android may have cached answers that the new choice of lists would decide differently.
        val chosenAnew = before != Prefs(context).compiledSources
        if (Filter.size > 0 && (wasEmpty || chosenAnew)) AdVpnService.restartIfRunning(context)
        QuickControls.refresh(context)
    }

    fun folder(context: Context) = File(context.filesDir, "lists")

    /** On failure the previous blocklist stays active. */
    private fun refreshLists(context: Context, offline: Boolean, fresh: Boolean) {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val prefs = Prefs(context)
            val dir = folder(context).apply { mkdirs() }
            val sources = Sources.enabled(prefs)
            val downloader = ListDownloader(prefs, dir, fresh)
            val downloads = sources.map { s -> pool.submit(Callable { downloader.fetch(s, offline) }) }

            val failed = ArrayList<String>()
            val results = downloads.map { it.get() }
            sources.zip(results).forEach { (source, result) ->
                if (!result.complete) failed += context.getString(source.title)
            }
            // Usually nothing changed since yesterday, and then there is nothing to compile.
            val files = results.flatMap { it.files } + Sources.standIns(dir, sources)
            val ids = sources.map { it.id }.toSet()
            if (results.any { it.changed } || ids != prefs.compiledSources || Filter.size == 0) {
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
            removeUnused(prefs, Sources.unused(dir, files, sources, failed.isEmpty()))
            if (failed.isEmpty() && !offline) prefs.lastUpdate = System.currentTimeMillis()
            lastError = if (failed.isEmpty()) null
            else context.getString(
                if (results.any { it.refused }) R.string.update_refused else R.string.update_partial, failed.joinToString(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "List update failed", e)
            lastError = context.getString(R.string.update_failed)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun removeUnused(prefs: Prefs, files: List<File>) {
        if (files.isEmpty()) return
        val edit = prefs.raw.edit()
        for (file in files) if (file.delete()) edit.remove("etag:${file.name}")
        edit.apply()
    }

    /** The lists in use that block [site]. Reads them all, so not for the main thread. */
    fun listsBlocking(context: Context, site: String): List<Source> =
        Sources.enabled(Prefs(context)).filter { Sources.blocks(folder(context), it, site) }
}
