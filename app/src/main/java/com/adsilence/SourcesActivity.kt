package com.adsilence

import android.os.Bundle

/** Switches individual filter lists on and off. */
class SourcesActivity : ListScreen(R.string.filter_lists, R.string.sources_hint) {
    private lateinit var before: Set<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        before = Prefs(this).disabledSources
        refresh()
    }

    private fun refresh() {
        val disabled = Prefs(this).disabledSources
        show(
            ListUpdater.sourcesFor(Prefs(this).strength).map {
                Row(it.id, getString(it.title), getString(it.detail), null, it.id !in disabled)
            },
            R.string.loading,
        )
    }

    override fun onRowClick(row: Row) {
        val prefs = Prefs(this)
        prefs.disabledSources = toggled(prefs.disabledSources, row.key)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        val now = Prefs(this).disabledSources
        if (now != before) ListUpdater.updateInBackground(this)
        before = now
    }
}
