package com.adsilence

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/** Decides what is blocked: the compiled lists, minus the sites the user allowed. */
object Filter {
    @Volatile private var blocklist = Blocklist.EMPTY
    @Volatile private var allowed: Set<String> = emptySet()

    /** Number of blocked domains; zero until lists have been downloaded. */
    val size get() = blocklist.size

    fun load(context: Context) {
        allowed = Prefs(context).allowedDomains
        val file = file(context)
        if (!file.exists()) return
        try {
            blocklist = Blocklist.load(file)
        } catch (e: IOException) {
            Log.w(TAG, "Discarding unreadable blocklist", e)
            file.delete()
        }
    }

    fun install(context: Context, list: Blocklist) {
        list.save(file(context))
        blocklist = list
    }

    fun setAllowed(context: Context, domains: Set<String>) {
        Prefs(context).allowedDomains = domains
        allowed = domains
    }

    fun shouldBlock(host: String) = blocklist.isBlocked(host) && !isAllowed(host)

    /** For a [host] that is not blocked itself but is an alias for something that may be. */
    fun shouldBlockAlias(host: String, aliases: List<String>) =
        aliases.any(::shouldBlock) && !isAllowed(host) && !blocklist.isExempt(host)

    /** Whether the user allowed [host] or a domain above it. */
    fun isAllowed(host: String): Boolean {
        val allowed = allowed
        if (allowed.isEmpty()) return false
        var name = host
        while (name.isNotEmpty()) {
            if (name in allowed) return true
            name = name.substringAfter('.', "")
        }
        return false
    }

    private fun file(context: Context) = File(context.filesDir, "blocklist.bin")
}
