package com.adsilence

import android.app.AlertDialog
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Switches filter lists on and off, shows what they take up and finds the one that blocks a site. */
class SourcesActivity : ListScreen(R.string.filter_lists, R.string.sources_hint) {
    private lateinit var before: Set<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        before = Prefs(this).disabledSources
        findViewById<Button>(R.id.toolbar_action).apply {
            visibility = View.VISIBLE
            setText(R.string.lists_fresh)
            setOnClickListener { confirmFresh() }
        }
        findViewById<View>(R.id.input_row).visibility = View.VISIBLE
        findViewById<Button>(R.id.add).apply {
            setText(R.string.check)
            setOnClickListener { check() }
        }
        findViewById<EditText>(R.id.input).apply {
            setHint(R.string.check_input)
            setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) check() } }
        }
    }

    override fun onResume() {
        super.onResume()
        QuickControls.onChange = ::refresh
        refresh()
    }

    private fun refresh() {
        val disabled = Prefs(this).disabledSources
        val dir = ListUpdater.folder(this)
        findViewById<Button>(R.id.toolbar_action).isEnabled = !ListUpdater.updating
        findViewById<TextView>(R.id.hint).text =
            if (ListUpdater.updating) getString(R.string.updating)
            else getString(R.string.sources_hint, Formatter.formatShortFileSize(this, Sources.bytes(dir)))
        show(
            Sources.at(Prefs(this).strength).map {
                val on = it.id !in disabled
                val bytes = if (on) Sources.bytes(dir, it) else 0
                val detail = getString(it.detail)
                Row(
                    it.id, getString(it.title),
                    if (bytes == 0L) detail
                    else getString(R.string.source_size, detail, Formatter.formatShortFileSize(this, bytes)),
                    null, on,
                )
            },
            R.string.loading,
        )
    }

    private fun confirmFresh() {
        AlertDialog.Builder(this)
            .setTitle(R.string.lists_fresh_title)
            .setMessage(R.string.lists_fresh_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.lists_fresh) { _, _ ->
                before = Prefs(this).disabledSources // this applies those changes too
                ListUpdater.updateInBackground(this, fresh = true)
                refresh()
            }
            .show()
    }

    private fun check() {
        val input = findViewById<EditText>(R.id.input)
        val site = typedSite(input) ?: return
        if (Filter.shouldBlock(site)) return confirmAllow(site) { input.text.clear() } // names the lists
        AlertDialog.Builder(this)
            .setTitle(site)
            .setMessage(if (Filter.isAllowed(site)) R.string.check_allowed else R.string.check_free)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    override fun onRowClick(row: Row) {
        val prefs = Prefs(this)
        prefs.disabledSources = toggled(prefs.disabledSources, row.key)
        refresh()
    }

    override fun onPause() {
        QuickControls.onChange = null
        super.onPause()
        val now = Prefs(this).disabledSources
        if (now != before) ListUpdater.updateInBackground(this)
        before = now
    }
}
