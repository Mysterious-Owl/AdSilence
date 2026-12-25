package com.adsilence

import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText

/** Chooses apps that skip the VPN altogether. */
class AppsActivity : ListScreen(R.string.excluded_apps, R.string.apps_hint) {
    private class InstalledApp(val id: String, val label: String, val icon: Drawable)

    private var apps: List<InstalledApp> = emptyList()
    private lateinit var before: Set<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        before = Prefs(this).excludedApps
        show(emptyList(), R.string.loading)
        findViewById<View>(R.id.input_row).visibility = View.VISIBLE
        findViewById<View>(R.id.add).visibility = View.GONE
        findViewById<EditText>(R.id.input).apply {
            setHint(R.string.search_apps)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable) = refresh()
            })
        }
        findViewById<Button>(R.id.action).apply {
            setText(R.string.exclude_banks)
            setOnClickListener { excludeBanks() }
        }
        Thread {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val found = packageManager.queryIntentActivities(launcher, 0)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != packageName }
                .map {
                    val info = it.activityInfo.applicationInfo
                    InstalledApp(info.packageName, info.loadLabel(packageManager).toString(), info.loadIcon(packageManager))
                }
                .sortedWith(compareBy({ it.id !in before }, { it.label.lowercase() }))
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                apps = found
                findViewById<View>(R.id.action).visibility = View.VISIBLE
                refresh()
            }
        }.start()
    }

    private fun refresh() {
        val excluded = Prefs(this).excludedApps
        val search = findViewById<EditText>(R.id.input).text.trim()
        show(
            apps.filter { it.label.contains(search, ignoreCase = true) }
                .map { Row(it.id, it.label, null, it.icon, it.id in excluded) },
            if (apps.isEmpty()) R.string.loading else R.string.no_match,
        )
    }

    private fun excludeBanks() {
        val prefs = Prefs(this)
        val banks = apps.filter { BankApps.matches(it.id, it.label) }
        prefs.excludedApps = prefs.excludedApps + banks.map { it.id }
        prefs.banksChecked = true
        apps = apps.sortedWith(compareBy({ it.id !in prefs.excludedApps }, { it.label.lowercase() }))
        refresh()
        AlertDialog.Builder(this)
            .setTitle(if (banks.isEmpty()) R.string.banks_none else R.string.banks_done)
            .setMessage(if (banks.isEmpty()) getString(R.string.banks_none_detail) else banks.joinToString("\n") { it.label })
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    override fun onRowClick(row: Row) {
        val prefs = Prefs(this)
        prefs.excludedApps = toggled(prefs.excludedApps, row.key)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        val now = Prefs(this).excludedApps
        if (now != before) AdVpnService.restartIfRunning(this)
        before = now
    }
}
