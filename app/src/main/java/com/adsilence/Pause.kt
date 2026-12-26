package com.adsilence

import android.content.Context
import android.text.format.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/** How long blocking can be paused, wherever the pause is started from. */
enum class PauseLength(minutes: Long, val title: Int) {
    SHORT(5, R.string.pause_5),
    MEDIUM(30, R.string.pause_30),
    LONG(60, R.string.pause_60);

    val millis = TimeUnit.MINUTES.toMillis(minutes)
}

object Pause {
    /**
     * Milliseconds left of a pause that ends at [until], or 0 when it is over. An end further
     * away than the longest pause means the clock was changed, and counts as over.
     */
    fun left(until: Long, now: Long = System.currentTimeMillis()): Long =
        (until - now).takeIf { it in 1..PauseLength.LONG.millis } ?: 0

    /** Minutes and seconds, such as 4:05. Rounds up, so that it ends when it reaches zero. */
    fun countdown(millis: Long): String {
        val seconds = (millis.coerceAtLeast(0) + 999) / 1000
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    fun backOnAt(context: Context): String = context.getString(
        R.string.back_on_at, DateFormat.getTimeFormat(context).format(Date(AdVpnService.pausedUntil)),
    )
}
