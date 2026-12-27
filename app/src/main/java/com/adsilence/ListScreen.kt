package com.adsilence

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.IDN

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
}

/** [onDone] runs after the user agreed, for screens that show what is allowed. Says which lists block it. */
fun Activity.confirmAllow(domain: String, onDone: () -> Unit) {
    val dialog = AlertDialog.Builder(this)
        .setTitle(getString(R.string.allow_title, domain))
        .setMessage(R.string.allow_message)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.allow) { _, _ ->
            setAllowed(Prefs(this).allowedDomains + domain)
            Toast.makeText(this, getString(R.string.allowed_toast, domain), Toast.LENGTH_SHORT).show()
            onDone()
        }
        .show()
    val app = applicationContext
    Thread {
        val lists = ListUpdater.listsBlocking(app, domain).joinToString { getString(it.title) }
        if (lists.isNotEmpty()) runOnUiThread {
            if (dialog.isShowing) dialog.setMessage(getString(R.string.allow_message_lists, lists, getString(R.string.allow_message)))
        }
    }.start()
}

fun Activity.confirmRemove(domain: String, onDone: () -> Unit) {
    AlertDialog.Builder(this)
        .setTitle(getString(R.string.remove_title, domain))
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.remove) { _, _ ->
            setAllowed(Prefs(this).allowedDomains - domain)
            onDone()
        }
        .show()
}

/** Offers to allow a server, or to take that back. */
fun Activity.changeAllowed(domain: String, onDone: () -> Unit) = when {
    domain in Prefs(this).allowedDomains -> confirmRemove(domain, onDone)
    Filter.isAllowed(domain) -> Unit // through a domain above it
    else -> confirmAllow(domain, onDone)
}

fun Activity.setAllowed(domains: Set<String>) {
    Filter.setAllowed(this, domains)
    AdVpnService.restartIfRunning(this)
}

/** The site in [input], as a bare domain. Accepts a pasted link too. Null, with a message, if it is not one. */
fun Activity.typedSite(input: EditText): String? {
    val typed = input.text.toString().trim().lowercase()
        .substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.")
    val domain = try {
        IDN.toASCII(typed) // names in other scripts are looked up in this form
    } catch (_: IllegalArgumentException) {
        ""
    }
    if (FilterParser.isDomain(domain)) return domain
    input.error = getString(R.string.invalid_domain)
    return null
}

fun toggled(set: Set<String>, item: String) = if (item in set) set - item else set + item
