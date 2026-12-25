package com.adsilence

/** Requests per app per day. Holds counts only, never which sites were visited. */
class Usage {
    class Count(var total: Long = 0, var blocked: Long = 0)

    private val days = sortedMapOf<Long, HashMap<String, Count>>()

    @Synchronized
    fun record(day: Long, app: String, blocked: Boolean) = add(day, app, 1, if (blocked) 1 else 0)

    private fun add(day: Long, app: String, total: Long, blocked: Long) {
        val count = days.getOrPut(day) { HashMap() }.getOrPut(app) { Count() }
        count.total += total
        count.blocked += blocked
    }

    @Synchronized
    fun since(firstDay: Long): Map<String, Count> {
        val result = HashMap<String, Count>()
        for ((day, apps) in days) if (day >= firstDay) for ((app, c) in apps) {
            val sum = result.getOrPut(app) { Count() }
            sum.total += c.total
            sum.blocked += c.blocked
        }
        return result
    }

    @Synchronized
    fun dropBefore(day: Long) { days.keys.removeAll { it < day } }

    @Synchronized
    fun clear() = days.clear()

    @Synchronized
    fun serialize(): String = buildString {
        for ((day, apps) in days) for ((app, c) in apps) {
            append(day).append('\t').append(app).append('\t')
                .append(c.total).append('\t').append(c.blocked).append('\n')
        }
    }

    @Synchronized
    fun restore(text: String) {
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            if (f.size != 4) continue
            add(f[0].toLongOrNull() ?: continue, f[1], f[2].toLongOrNull() ?: continue, f[3].toLongOrNull() ?: continue)
        }
    }
}
