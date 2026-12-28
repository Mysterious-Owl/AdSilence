package com.adsilence

import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches lists and the files they include into [dir], skipping those that have not changed.
 * With [fresh], fetches everything again and does not compare it with what is there.
 */
class ListDownloader(private val prefs: Prefs, private val dir: File, private val fresh: Boolean = false) {
    /**
     * [files] may be copies from an earlier download when the fetch was not [complete]. Something was
     * [refused] when it did not pass [ListCheck].
     */
    class Fetched(val files: List<File>, val complete: Boolean, val changed: Boolean, val refused: Boolean)

    private class Refused(message: String) : IOException(message)

    /** With [offline], downloads only what is not on the phone yet. */
    fun fetch(source: Source, offline: Boolean): Fetched {
        val files = ArrayList<File>()
        var complete = true
        var changed = false
        var refused = false
        fun fetchOne(url: String, name: String): List<String> {
            val file = File(dir, name)
            try {
                if (!(offline && file.exists()) && download(url, file)) changed = true
            } catch (e: IOException) {
                Log.w(TAG, "Could not refresh $url", e)
                complete = false
                if (e is Refused) refused = true
            }
            if (!file.exists()) return emptyList()
            files += file // possibly the copy from an earlier download
            return file.useLines { FilterParser.parse(it, null) }
        }

        val base = source.url.substringBeforeLast('/')
        fetchOne(source.url, "${source.id}.txt")
            .filter { it.matches(Regex("""[A-Za-z0-9_-]+\.txt""")) } // same folder only
            .distinct().take(ListCheck.MAX_INCLUDES)
            .forEach { fetchOne("$base/$it", "${source.id}--$it") }
        return Fetched(files, complete, changed, refused)
    }

    /** Returns whether the file is new or different. */
    private fun download(url: String, target: File): Boolean {
        val etagKey = "etag:${target.name}"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (target.exists() && !fresh) {
                prefs.raw.getString(etagKey, null)?.let { connection.setRequestProperty("If-None-Match", it) }
            }
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> return false
                HttpURLConnection.HTTP_OK -> Unit
                else -> throw IOException("HTTP $code")
            }
            val tmp = File(target.path + ".tmp")
            try {
                save(connection.inputStream, tmp)
                ListCheck.problem(tmp, target.takeIf { it.exists() && !fresh })?.let { throw Refused("The list $it") }
                if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
            } finally {
                tmp.delete()
            }
            prefs.raw.edit().putString(etagKey, connection.getHeaderField("ETag")).apply()
            return true
        } finally {
            connection.disconnect()
        }
    }

    private fun save(from: InputStream, tmp: File) = from.use { input ->
        tmp.outputStream().use { output ->
            val buffer = ByteArray(1 shl 16)
            var total = 0L
            var line = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                for (i in 0 until n) {
                    if (buffer[i] == '\n'.code.toByte()) line = 0
                    else if (++line > ListCheck.MAX_LINE_BYTES) throw Refused("The list has an endless line")
                }
                if (total > ListCheck.MAX_FILE_BYTES) throw Refused("The list is too large")
                output.write(buffer, 0, n)
            }
            if (total == 0L) throw IOException("List is empty")
        }
    }
}
