package com.adsilence

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    val raw: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Whether the user wants protection on; survives reboots. */
    var enabled: Boolean
        get() = raw.getBoolean("enabled", false)
        set(v) = raw.edit().putBoolean("enabled", v).apply()

    /** Protection was on and something other than the user stopped it. */
    var interrupted: Boolean
        get() = raw.getBoolean("interrupted", false)
        set(v) = raw.edit().putBoolean("interrupted", v).apply()

    /** The step "Skip bank apps" of the setup, also done by skipping any app. */
    var banksChecked: Boolean
        get() = raw.getBoolean("banksChecked", false) || excludedApps.isNotEmpty()
        set(v) = raw.edit().putBoolean("banksChecked", v).apply()

    /** When the latest pause ends; still set if Android stops the app meanwhile. */
    var pausedUntil: Long
        get() = raw.getLong("pausedUntil", 0)
        set(v) = raw.edit().putLong("pausedUntil", v).apply()

    var startOnBoot: Boolean
        get() = raw.getBoolean("startOnBoot", true)
        set(v) = raw.edit().putBoolean("startOnBoot", v).apply()

    var allowedDomains: Set<String>
        get() = set("allowedDomains")
        set(v) = raw.edit().putStringSet("allowedDomains", v).apply()

    var excludedApps: Set<String>
        get() = set("excludedApps")
        set(v) = raw.edit().putStringSet("excludedApps", v).apply()

    var disabledSources: Set<String>
        get() = set("disabledSources")
        set(v) = raw.edit().putStringSet("disabledSources", v).apply()

    var dnsProvider: DnsProvider
        get() = DnsProvider.available.find { it.name == raw.getString("dnsProvider", null) } ?: DnsProvider.NETWORK
        set(v) = raw.edit().putString("dnsProvider", v.name).apply()

    /** With encrypted DNS chosen, never fall back to ordinary DNS. */
    var strictDns: Boolean
        get() = raw.getBoolean("strictDns", false)
        set(v) = raw.edit().putBoolean("strictDns", v).apply()

    /** Stop apps from asking other DNS servers, which would go around the blocking. */
    var blockDnsBypass: Boolean
        get() = raw.getBoolean("blockDnsBypass", false)
        set(v) = raw.edit().putBoolean("blockDnsBypass", v).apply()

    var strength: Strength
        get() = Strength.entries.find { it.name == raw.getString("strength", null) } ?: Strength.BALANCED
        set(v) = raw.edit().putString("strength", v.name).apply()

    /** The sources that went into the current blocklist. */
    var compiledSources: Set<String>
        get() = set("compiledSources")
        set(v) = raw.edit().putStringSet("compiledSources", v).apply()

    var lastUpdate: Long
        get() = raw.getLong("lastUpdate", 0)
        set(v) = raw.edit().putLong("lastUpdate", v).apply()

    var blockedTotal: Long
        get() = raw.getLong("blockedTotal", 0)
        set(v) = raw.edit().putLong("blockedTotal", v).apply()

    // SharedPreferences forbids modifying the set it returns, so hand out a copy.
    private fun set(key: String): Set<String> = raw.getStringSet(key, emptySet())!!.toSet()
}
