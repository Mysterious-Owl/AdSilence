package com.adsilence

import android.content.Context

/** What puts right a state in which ads are not blocked. */
enum class Fix(val label: Int) {
    TURN_ON(R.string.fix_turn_on),
    PRIVATE_DNS(R.string.fix_private_dns),
    UPDATE_LISTS(R.string.fix_update_lists),
    CHOOSE_LISTS(R.string.fix_choose_lists),
}

/**
 * Whether ads are really being blocked, and if not, why. The main screen, widget, tile and
 * notification all show this, so that none of them looks fine while ads get through.
 *
 * [short] is for the widget. States with one are those the user should know about.
 */
enum class Protection(val title: Int, val reason: Int = 0, val short: Int = 0, val fix: Fix? = null) {
    BLOCKING(R.string.status_on),
    OFF(R.string.status_off),
    STARTING(R.string.status_starting),
    PAUSED(R.string.status_paused),
    STOPPED(R.string.status_stopped, R.string.reason_stopped, R.string.short_stopped, Fix.TURN_ON),
    PRIVATE_DNS(R.string.status_not_blocking, R.string.reason_private_dns, R.string.short_private_dns, Fix.PRIVATE_DNS),
    LISTS_OFF(R.string.status_not_blocking, R.string.reason_lists_off, R.string.short_lists_off, Fix.CHOOSE_LISTS),
    LOADING_LISTS(R.string.status_not_yet, R.string.reason_loading, R.string.short_loading),
    NO_LISTS(R.string.status_not_yet, R.string.reason_no_lists, R.string.short_no_lists, Fix.UPDATE_LISTS);

    val needsAttention get() = short != 0

    companion object {
        fun now(context: Context): Protection {
            val prefs = Prefs(context)
            return of(
                running = AdVpnService.running,
                paused = AdVpnService.pausedUntil != 0L,
                starting = AdVpnService.starting,
                // Without "start when the phone restarts", being off after a restart is as asked.
                stopped = prefs.interrupted || (prefs.enabled && prefs.startOnBoot),
                privateDns = AdVpnService.privateDnsServer != null,
                anyListOn = Sources.at(prefs.strength).any { it.id !in prefs.disabledSources },
                hasLists = Filter.size > 0,
                updating = ListUpdater.updating,
            )
        }

        fun of(
            running: Boolean, paused: Boolean, starting: Boolean, stopped: Boolean,
            privateDns: Boolean, anyListOn: Boolean, hasLists: Boolean, updating: Boolean,
        ) = when {
            paused -> PAUSED
            !running && starting -> STARTING
            !running -> if (stopped) STOPPED else OFF
            privateDns -> PRIVATE_DNS
            !anyListOn -> LISTS_OFF
            hasLists -> BLOCKING
            updating -> LOADING_LISTS
            else -> NO_LISTS
        }
    }
}
