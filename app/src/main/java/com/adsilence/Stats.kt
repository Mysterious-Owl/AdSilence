package com.adsilence

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Counts requests per app. Only counts are saved; domains stay in memory. */
object Stats {
    const val KEEP_DAYS = 30
    const val SYSTEM_APP = "android"
    const val UNKNOWN_APP = "?"

    private val usage = Usage()
    private val blocked = AtomicLong()
    private val recentlyBlocked = RequestLog(300)
    private val recentByApp = ConcurrentHashMap<String, RequestLog>()
    private val appsByUid = ConcurrentHashMap<Int, String>()

    /** Since the app was installed. */
    val blockedTotal get() = blocked.get()

    /** Called after each request, on a background thread. */
    @Volatile var onRecord: (() -> Unit)? = null

    fun load(context: Context) {
        blocked.set(Prefs(context).blockedTotal)
        try {
            file(context).takeIf { it.exists() }?.let { usage.restore(it.readText()) }
        } catch (e: IOException) {
            Log.w(TAG, "Could not read usage history", e)
        }
    }

    @Synchronized
    fun save(context: Context) {
        Prefs(context).blockedTotal = blocked.get()
        appsByUid.clear() // apps may have been installed or removed
        usage.dropBefore(currentDay() - KEEP_DAYS + 1)
        try {
            val tmp = File(context.filesDir, "usage.tmp")
            tmp.writeText(usage.serialize())
            if (!tmp.renameTo(file(context))) throw IOException("rename failed")
        } catch (e: IOException) {
            Log.w(TAG, "Could not save usage history", e)
        }
    }

    fun record(app: String, domain: String, isBlocked: Boolean) {
        usage.record(currentDay(), app, isBlocked)
        recentByApp.getOrPut(app) { RequestLog(100) }.add(domain, isBlocked)
        if (isBlocked) {
            blocked.incrementAndGet()
            recentlyBlocked.add(domain, true)
        }
        onRecord?.invoke()
    }

    /** Package name owning [uid]; the many parts of Android itself share one entry. */
    fun appFor(context: Context, uid: Int): String = when {
        uid < 0 -> UNKNOWN_APP
        uid % 100_000 < 10_000 -> SYSTEM_APP
        else -> appsByUid.getOrPut(uid) {
            context.packageManager.getPackagesForUid(uid)?.minOrNull() ?: UNKNOWN_APP
        }
    }

    fun recentlyBlocked() = recentlyBlocked.newestFirst()
    fun recentFor(app: String) = recentByApp[app]?.newestFirst().orEmpty()

    /** Apps with the servers blocked for them, both newest first. */
    fun appsByLatestBlock() = byLatestBlock(recentByApp.mapValues { it.value.newestFirst() })

    fun byLatestBlock(logs: Map<String, List<RequestLog.Entry>>): List<Pair<String, List<RequestLog.Entry>>> =
        logs.map { (app, log) -> app to log.filter { it.blocked } }
            .filter { it.second.isNotEmpty() }
            .sortedByDescending { it.second.first().lastSeen }

    /** Counts per app for the last [days] days, today included. */
    fun lastDays(days: Int) = usage.since(currentDay() - days + 1)

    fun today(): Usage.Count = lastDays(1).values.total()

    fun clear(context: Context) {
        usage.clear()
        recentByApp.clear()
        save(context)
    }

    private fun currentDay() = LocalDate.now().toEpochDay()
    private fun file(context: Context) = File(context.filesDir, "usage.tsv")
}

fun Collection<Usage.Count>.total() = Usage.Count(sumOf { it.total }, sumOf { it.blocked })
