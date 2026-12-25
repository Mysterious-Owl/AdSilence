package com.adsilence

/** The most recent domains, newest first. Kept in memory only, never written to storage. */
class RequestLog(private val limit: Int) {
    class Entry(val domain: String, val count: Int, val lastSeen: Long, val blocked: Boolean)

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun add(domain: String, blocked: Boolean, now: Long = System.currentTimeMillis()) {
        val previous = entries.remove(domain) // re-insert so the newest is last
        entries[domain] = Entry(domain, (previous?.count ?: 0) + 1, now, blocked)
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun newestFirst(): List<Entry> = ArrayList(entries.values).apply { reverse() }
}
