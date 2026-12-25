package com.adsilence

import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Fetches lists and the files they include into [dir], skipping those that have not changed. */
class ListDownloader(private val prefs: Prefs, private val dir: File) {
    /** [files] may be copies from an earlier download when the fetch was not [complete]. */
    class Fetched(val files: List<File>, val complete: Boolean, val changed: Boolean)

    /** With [offline], downloads only what is not on the phone yet. */
    fun fetch(source: Source, offline: Boolean): Fetched {
        val files = ArrayList<File>()
        var complete = true
        var changed = false
        fun fetchOne(url: String, name: String): List<String> {
            val file = File(dir, name)
            try {
                if (!(offline && file.exists()) && download(url, file)) changed = true
            } catch (e: IOException) {
                Log.w(TAG, "Could not refresh $url", e)
                complete = false
            }
            if (!file.exists()) return emptyList()
            files += file // possibly the copy from an earlier download
            return file.useLines { FilterParser.parse(it, null) }
        }

        val base = source.url.substringBeforeLast('/')
        fetchOne(source.url, "${source.id}.txt")
            .filter { it.matches(Regex("""[A-Za-z0-9_-]+\.txt""")) } // same folder only
            .forEach { fetchOne("$base/$it", "${source.id}--$it") }
        return Fetched(files, complete, changed)
    }

    /** Returns whether the file is new or different. */
    private fun download(url: String, target: File): Boolean {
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

    private companion object {
        const val MAX_BYTES = 40L * 1024 * 1024
    }
}
