package com.adsilence

/** Big-endian 16-bit access, shared by the DNS and IP code. */
internal fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff shl 8) or (b[i + 1].toInt() and 0xff)

internal fun put16(b: ByteArray, i: Int, v: Int) {
    b[i] = (v shr 8).toByte()
    b[i + 1] = v.toByte()
}
