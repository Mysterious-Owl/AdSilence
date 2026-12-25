package com.adsilence

import android.app.AlertDialog
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.net.IDN

class LogActivity : ListScreen(R.string.blocked_log, R.string.log_hint) {
    override fun onResume() {
        super.onResume()
        show(
            Stats.recentlyBlocked().map {
                val ago = DateUtils.getRelativeTimeSpanString(
                    it.lastSeen, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS,
                )
                Row(it.domain, it.domain, getString(R.string.log_row, it.count, ago))
            },
            R.string.log_empty,
        )
    }

    override fun onRowClick(row: Row) = confirmAllow(row.key)
}

class AllowedActivity : ListScreen(R.string.allowed_sites, R.string.allowed_hint) {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<View>(R.id.input_row).visibility = View.VISIBLE
        findViewById<View>(R.id.add).setOnClickListener { add() }
        findViewById<EditText>(R.id.input).setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_DONE).also { if (it) add() }
        }
        refresh()
    }

    private fun refresh() =
        show(Prefs(this).allowedDomains.sorted().map { Row(it, it) }, R.string.allowed_empty)

    private fun add() {
        val input = findViewById<EditText>(R.id.input)
        // Accept a pasted link as well as a bare domain.
        val typed = input.text.toString().trim().lowercase()
            .substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.")
        val domain = try {
            IDN.toASCII(typed) // names in other scripts are looked up in this form
        } catch (_: IllegalArgumentException) {
            ""
        }
        if (!FilterParser.isDomain(domain)) {
            input.error = getString(R.string.invalid_domain)
            return
        }
        setAllowed(Prefs(this).allowedDomains + domain)
        input.text.clear()
        refresh()
    }

    override fun onRowClick(row: Row) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_title, row.key))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove) { _, _ ->
                setAllowed(Prefs(this).allowedDomains - row.key)
                refresh()
            }
            .show()
    }
}
