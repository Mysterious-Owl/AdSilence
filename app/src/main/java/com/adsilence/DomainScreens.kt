package com.adsilence

import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText

class LogActivity : ListScreen(R.string.blocked_log, R.string.log_hint) {
    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        show(
            Stats.recentlyBlocked().map {
                val ago = DateUtils.getRelativeTimeSpanString(
                    it.lastSeen, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS,
                )
                Row(
                    it.domain, it.domain,
                    if (Filter.isAllowed(it.domain)) getString(R.string.allowed_now) else getString(R.string.log_row, it.count, ago),
                )
            },
            R.string.log_empty,
        )
    }

    override fun onRowClick(row: Row) = changeAllowed(row.key, ::refresh)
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
        val domain = typedSite(input) ?: return
        setAllowed(Prefs(this).allowedDomains + domain)
        input.text.clear()
        refresh()
    }

    override fun onRowClick(row: Row) = confirmRemove(row.key, ::refresh)
}
