package com.adsilence

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class Row(
    val key: String,
    val title: String,
    val detail: String? = null,
    val icon: Drawable? = null,
    val checked: Boolean? = null,
    val bar: Bar? = null,
)

/** Both values are out of 1000 and start from zero; blocked is drawn over total. */
class Bar(val blocked: Int, val total: Int)

/** Shared scaffold: a title, a hint and a list of tappable rows. */
abstract class ListScreen(private val titleRes: Int, private val hintRes: Int) : Activity() {
    private var rows: List<Row> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled ?: layoutInflater.inflate(R.layout.row, parent, false)
            val row = rows[position]
            view.findViewById<TextView>(R.id.row_title).text = row.title
            view.findViewById<TextView>(R.id.row_detail).apply {
                text = row.detail
                visibility = if (row.detail == null) View.GONE else View.VISIBLE
            }
            view.findViewById<ImageView>(R.id.row_icon).apply {
                setImageDrawable(row.icon)
                visibility = if (row.icon == null) View.GONE else View.VISIBLE
            }
            view.findViewById<CheckBox>(R.id.row_check).apply {
                visibility = if (row.checked == null) View.GONE else View.VISIBLE
                isChecked = row.checked == true
            }
            view.findViewById<ProgressBar>(R.id.row_bar).apply {
                visibility = if (row.bar == null) View.GONE else View.VISIBLE
                progress = row.bar?.blocked ?: 0
                secondaryProgress = row.bar?.total ?: 0
            }
            return view
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.list_screen)
        findViewById<TextView>(R.id.title).setText(titleRes)
        findViewById<TextView>(R.id.hint).setText(hintRes)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<ListView>(R.id.list).apply {
            adapter = this@ListScreen.adapter
            emptyView = this@ListScreen.findViewById(R.id.empty)
            setOnItemClickListener { _, _, position, _ -> onRowClick(rows[position]) }
        }
    }

    protected fun show(rows: List<Row>, emptyText: Int) {
        findViewById<TextView>(R.id.empty).setText(emptyText)
        this.rows = rows
        adapter.notifyDataSetChanged()
    }

    protected abstract fun onRowClick(row: Row)

    protected fun setAllowed(domains: Set<String>) {
        Filter.setAllowed(this, domains)
        AdVpnService.restartIfRunning(this)
    }

    protected fun confirmAllow(domain: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.allow_title, domain))
            .setMessage(R.string.allow_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.allow) { _, _ ->
                setAllowed(Prefs(this).allowedDomains + domain)
                Toast.makeText(this, getString(R.string.allowed_toast, domain), Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    protected fun toggled(set: Set<String>, item: String) = if (item in set) set - item else set + item
}
