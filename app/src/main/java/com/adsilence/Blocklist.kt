package com.adsilence

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Compiled rules, stored as sorted 64-bit hashes: about 200k domains fit in under 2 MB
 * instead of the tens of MB a set of strings would need.
 *
 * Names are hashed from right to left, so one pass over "a.b.com" yields the hashes of
 * "b.com" and "a.b.com" without creating any strings.
 */
class Blocklist(
    private val blockTree: LongArray, // the domain and all its subdomains
    private val blockExact: LongArray, // only that host name
    private val allowTree: LongArray,
) {
    val size get() = blockTree.size + blockExact.size

    fun isBlocked(host: String): Boolean {
        var hash = SEED
        var dots = 0
        var blocked = false
        for (i in host.lastIndex downTo 0) {
            // At a dot, [hash] covers everything to its right. Skip the bare top-level domain.
            if (host[i] == '.' && dots++ > 0) {
                if (hash in allowTree) return false
                blocked = blocked || hash in blockTree
            }
            hash = step(hash, host[i])
        }
        if (dots == 0 || hash in allowTree) return false
        return blocked || hash in blockTree || hash in blockExact
    }

    /** Whether a list makes an exception for [host] or a parent domain. */
    fun isExempt(host: String): Boolean {
        var hash = SEED
        for (i in host.lastIndex downTo 0) {
            if (host[i] == '.' && hash in allowTree) return true
            hash = step(hash, host[i])
        }
        return hash in allowTree
    }

    private operator fun LongArray.contains(hash: Long) = binarySearch(hash) >= 0

    fun save(file: File) {
        val arrays = arrayOf(blockTree, blockExact, allowTree)
        val buffer = ByteBuffer.allocate(4 + arrays.sumOf { 4 + it.size * 8 }).putInt(MAGIC)
        for (a in arrays) {
            buffer.putInt(a.size)
            buffer.asLongBuffer().put(a)
            buffer.position(buffer.position() + a.size * 8)
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(buffer.array())
        if (!tmp.renameTo(file)) throw IOException("Could not save the blocklist")
    }

    class Builder {
        private val tree = LongList()
        private val exact = LongList()
        private val allow = LongList()
        private val cancelled = HashSet<Long>()

        fun blockTree(domain: String) = tree.add(hash(domain))
        fun blockExact(domain: String) = exact.add(hash(domain))
        fun allowTree(domain: String) = allow.add(hash(domain))
        fun cancel(domain: String) { cancelled.add(hash(domain)) }

        fun addAll(other: Builder) {
            tree.addAll(other.tree)
            exact.addAll(other.exact)
            allow.addAll(other.allow)
            cancelled.addAll(other.cancelled)
        }

        fun build() = Blocklist(
            tree.sortedDistinct(cancelled), exact.sortedDistinct(cancelled), allow.sortedDistinct(emptySet()),
        )
    }

    private class LongList {
        private var items = LongArray(1024)
        private var size = 0

        fun add(v: Long) {
            if (size == items.size) items = items.copyOf(size * 2)
            items[size++] = v
        }

        fun addAll(other: LongList) {
            for (i in 0 until other.size) add(other.items[i])
        }

        fun sortedDistinct(except: Set<Long>): LongArray {
            val sorted = items.copyOf(size).apply { sort() }
            var n = 0
            for (v in sorted) if ((n == 0 || sorted[n - 1] != v) && v !in except) sorted[n++] = v
            return sorted.copyOf(n)
        }
    }

    companion object {
        private const val MAGIC = 0x41445302 // the last digit is the format version
        private const val SEED = -0x340d631b7bdddcdbL
        val EMPTY = Blocklist(LongArray(0), LongArray(0), LongArray(0))

        fun load(file: File): Blocklist {
            val buffer = ByteBuffer.wrap(file.readBytes())
            if (buffer.remaining() < 4 || buffer.getInt() != MAGIC) throw IOException("Unknown blocklist format")
            fun array(): LongArray {
                val n = if (buffer.remaining() < 4) -1 else buffer.getInt()
                if (n < 0 || n > buffer.remaining() / 8) throw IOException("Corrupt blocklist")
                return LongArray(n).also {
                    buffer.asLongBuffer().get(it)
                    buffer.position(buffer.position() + n * 8)
                }
            }
            return Blocklist(array(), array(), array())
        }

        private fun step(hash: Long, c: Char) = (hash xor c.code.toLong()) * 0x100000001b3L // FNV-1a

        private fun hash(s: String): Long {
            var h = SEED
            for (i in s.lastIndex downTo 0) h = step(h, s[i])
            return h
        }
    }
}
