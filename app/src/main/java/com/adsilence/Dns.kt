package com.adsilence

/** Minimal DNS wire-format helpers. Pure Kotlin so it can be unit tested. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    const val RCODE_SERVFAIL = 2
    const val RCODE_NXDOMAIN = 3
    private const val HEADER = 12
    private const val TYPE_CNAME = 5
    private const val TYPE_SOA = 6

    /** Lets Android remember a block rather than ask again; restarting the VPN clears it. */
    private const val BLOCKED_TTL_SECONDS = 15 * 60

    /** [end] is the offset just past the question section. */
    class Question(val name: String, val type: Int, val end: Int)

    fun parseQuestion(b: ByteArray, len: Int): Question? {
        if (len < HEADER || b[2].toInt() and 0x80 != 0 || u16(b, 4) != 1) return null
        val name = StringBuilder()
        var i = HEADER
        while (true) {
            if (i >= len) return null
            val labelLen = b[i].toInt() and 0xff
            i++
            if (labelLen == 0) break
            if (labelLen > 63 || i + labelLen > len) return null
            if (name.isNotEmpty()) name.append('.')
            repeat(labelLen) { name.append((b[i++].toInt() and 0xff).toChar().lowercaseChar()) }
            if (name.length > 253) return null
        }
        if (i + 4 > len) return null
        return Question(name.toString(), u16(b, i), i + 4)
    }

    /** 0.0.0.0 / :: for address lookups, an empty answer for everything else. */
    fun blockedReply(query: ByteArray, q: Question): ByteArray {
        val addressLen = when (q.type) {
            TYPE_A -> 4
            TYPE_AAAA -> 16
            else -> return emptyReply(query, q)
        }
        val out = reply(query, q, 0, 12 + addressLen)
        out[7] = 1 // one answer
        putRecordHeader(out, q.end, q.type, addressLen)
        return out
    }

    /** "No such record", with the SOA record that resolvers require before caching it. */
    private fun emptyReply(query: ByteArray, q: Question): ByteArray {
        val soaLen = 22 // two root names and five 32-bit numbers
        val out = reply(query, q, 0, 12 + soaLen)
        out[9] = 1 // one authority record
        putRecordHeader(out, q.end, TYPE_SOA, soaLen)
        put16(out, out.size - 2, BLOCKED_TTL_SECONDS) // how long to cache the absence
        return out
    }

    private fun putRecordHeader(out: ByteArray, at: Int, type: Int, dataLen: Int) {
        put16(out, at, 0xC000 or HEADER) // pointer to the name in the question
        put16(out, at + 2, type)
        put16(out, at + 4, 1) // class IN
        put16(out, at + 8, BLOCKED_TTL_SECONDS)
        put16(out, at + 10, dataLen)
    }

    /** Names that the answer says [q] is an alias for. Trackers hide behind these. */
    fun aliases(reply: ByteArray, q: Question): List<String> {
        val found = ArrayList<String>(2)
        var i = q.end
        repeat(u16(reply, 6)) {
            i = skipName(reply, i)
            if (i < 0 || i + 10 > reply.size) return found
            val data = i + 10
            if (u16(reply, i) == TYPE_CNAME) readName(reply, data)?.let(found::add)
            i = data + u16(reply, i + 8)
        }
        return found
    }

    /** Offset just past the name at [start], or -1 if it is malformed. */
    private fun skipName(b: ByteArray, start: Int): Int {
        var i = start
        while (i < b.size) {
            val n = b[i].toInt() and 0xff
            when {
                n == 0 -> return i + 1
                n >= 0xC0 -> return i + 2
                else -> i += n + 1
            }
        }
        return -1
    }

    private fun readName(b: ByteArray, start: Int): String? {
        val name = StringBuilder()
        var i = start
        var jumps = 0
        while (i < b.size) {
            val n = b[i].toInt() and 0xff
            if (n == 0) return name.toString()
            if (n >= 0xC0) {
                if (i + 1 >= b.size || ++jumps > 10) return null // pointers may form a loop
                i = u16(b, i) and 0x3fff
                continue
            }
            if (n > 63 || i + n >= b.size || name.length + n > 253) return null
            if (name.isNotEmpty()) name.append('.')
            for (k in i + 1..i + n) name.append((b[k].toInt() and 0xff).toChar().lowercaseChar())
            i += n + 1
        }
        return null
    }

    fun errorReply(query: ByteArray, q: Question, rcode: Int) = reply(query, q, rcode, 0)

    private fun reply(query: ByteArray, q: Question, rcode: Int, extra: Int): ByteArray {
        val out = ByteArray(q.end + extra)
        System.arraycopy(query, 0, out, 0, q.end)
        out[2] = (0x80 or (query[2].toInt() and 0x01)).toByte() // response, keep "recursion desired"
        out[3] = (0x80 or rcode).toByte() // recursion available
        for (i in 6 until HEADER) out[i] = 0
        return out
    }

    /** Guards against spoofed or stale upstream packets. */
    fun isReplyTo(query: ByteArray, q: Question, reply: ByteArray, len: Int): Boolean {
        if (len < q.end || reply[0] != query[0] || reply[1] != query[1]) return false
        if (reply[2].toInt() and 0x80 == 0 || u16(reply, 4) != 1) return false
        for (i in HEADER until q.end) if (lower(reply[i]) != lower(query[i])) return false
        return true
    }

    fun isTruncated(reply: ByteArray) = reply[2].toInt() and 0x02 != 0

    private fun lower(b: Byte) = if (b in 65..90) b + 32 else b.toInt()
}
