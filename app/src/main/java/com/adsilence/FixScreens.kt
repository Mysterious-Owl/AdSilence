package com.adsilence

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

private const val RECENT_MINUTES = 10

private fun ago(time: Long) =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS)

private fun Activity.agoShort(time: Long): CharSequence {
    val minutes = (System.currentTimeMillis() - time) / DateUtils.MINUTE_IN_MILLIS
    return when {
        minutes < 1 -> getString(R.string.just_now)
        minutes < 60 -> getString(R.string.minutes_ago, minutes)
        else -> ago(time)
    }
}

private fun Activity.recentlyBlocked(servers: List<RequestLog.Entry>): String {
    val since = System.currentTimeMillis() - RECENT_MINUTES * DateUtils.MINUTE_IN_MILLIS
    val count = servers.count { it.blocked && it.lastSeen >= since }
    return if (count == 0) getString(R.string.blocked_recently_none, RECENT_MINUTES)
    else resources.getQuantityString(R.plurals.blocked_recently, count, count, RECENT_MINUTES)
}

/** First step of a repair: which app has the problem? The newest blocks come first. */
class FixActivity : ListScreen(R.string.fix_title, R.string.fix_hint) {
    private val infos = HashMap<String, AppInfo>() // used on the loader thread only
    private val loader = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<Button>(R.id.action).apply {
            visibility = View.VISIBLE
            setText(R.string.fix_all_blocked)
            setOnClickListener { open(LogActivity::class.java) }
        }
    }

    override fun onResume() {
        super.onResume()
        loader.execute {
            val rows = Stats.appsByLatestBlock().map { (app, servers) ->
                val info = infos.getOrPut(app) { AppInfo.of(this, app) }
                Row(app, info.label, getString(R.string.fix_row, recentlyBlocked(servers), ago(servers.first().lastSeen)), info.icon)
            }
            runOnUiThread { show(rows, R.string.fix_empty) }
        }
    }

    override fun onDestroy() {
        loader.shutdown()
        super.onDestroy()
    }

    override fun onRowClick(row: Row) = startActivity(FixAppActivity.intent(this, row.key))
}

/** Second step: allow what was blocked for this app, newest first, and try the app again. */
class FixAppActivity : Activity() {
    private lateinit var app: String
    private var servers: List<RequestLog.Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = intent.getStringExtra(APP) ?: return finish()
        setContentView(R.layout.fix_app)
        val info = AppInfo.of(this, app)
        findViewById<ImageView>(R.id.app_icon).run {
            setImageDrawable(info.icon)
            clipToOutline = true
        }
        setText(R.id.app_name, info.label)
        onClick(R.id.back) { finish() }
        val excludable = app != Stats.SYSTEM_APP && app != Stats.UNKNOWN_APP
        setShown(R.id.exclude, excludable)
        onClick(R.id.exclude) {
            val prefs = Prefs(this)
            prefs.excludedApps = toggled(prefs.excludedApps, app)
            AdVpnService.restartIfRunning(this)
            render()
        }
    }

    /** The order is settled here, so that rows stay put while the user is deciding. */
    override fun onResume() {
        super.onResume()
        servers = Stats.recentFor(app).filter { it.blocked || Filter.isAllowed(it.domain) }
            .sortedBy { Filter.isAllowed(it.domain) } // the next one to try goes on top
        render()
    }

    private fun render() {
        val excluded = app in Prefs(this).excludedApps
        setText(R.id.app_detail, if (excluded) getString(R.string.app_is_excluded) else recentlyBlocked(servers))
        setText(R.id.exclude, getString(if (excluded) R.string.include_app else R.string.exclude_app))

        val newest = servers.firstOrNull()
        setText(R.id.newest_label, getString(if (newest == null) R.string.fix_app_empty else R.string.newest_blocked))
        setShown(R.id.newest, newest != null)
        if (newest != null) showNewest(newest)

        val others = findViewById<ViewGroup>(R.id.others)
        setShown(R.id.others_label, servers.size > 1)
        setShown(R.id.others, servers.size > 1)
        others.removeAllViews()
        for (server in servers.drop(1)) {
            val row = layoutInflater.inflate(R.layout.server_row, others, false)
            row.findViewById<TextView>(R.id.server).text = server.domain
            row.findViewById<TextView>(R.id.server_state).text =
                if (Filter.isAllowed(server.domain)) getString(R.string.allowed_now) else agoShort(server.lastSeen)
            row.setOnClickListener { changeAllowed(server.domain, ::render) }
            others.addView(row)
        }
    }

    private fun showNewest(server: RequestLog.Entry) {
        val allowed = Filter.isAllowed(server.domain)
        setText(R.id.newest_server, server.domain)
        setText(R.id.newest_state, if (allowed) getString(R.string.allowed_tip) else ago(server.lastSeen))
        setText(
            R.id.newest_action,
            getString(if (allowed) R.string.open_app else if (canOpen()) R.string.allow_and_open else R.string.allow),
        )
        setShown(R.id.newest_action, !allowed || canOpen())
        onClick(R.id.newest_action) {
            if (!allowed) {
                setAllowed(Prefs(this).allowedDomains + server.domain)
                render()
                if (canOpen()) {
                    Toast.makeText(this, getString(R.string.allowed_open_toast, server.domain), Toast.LENGTH_LONG).show()
                }
            }
            openApp()
        }
        // Not when a whole domain above this server is allowed.
        setShown(R.id.newest_undo, server.domain in Prefs(this).allowedDomains)
        onClick(R.id.newest_undo) {
            setAllowed(Prefs(this).allowedDomains - server.domain)
            render()
        }
    }

    private fun canOpen() = packageManager.getLaunchIntentForPackage(app) != null

    private fun openApp() {
        packageManager.getLaunchIntentForPackage(app)?.let(::startActivity)
    }

    companion object {
        private const val APP = "app"

        fun intent(context: Context, app: String) =
            Intent(context, FixAppActivity::class.java).putExtra(APP, app)
    }
}

/** What AdSilence leaves alone. */
class ExceptionsActivity : ListScreen(R.string.exceptions, R.string.exceptions_hint) {
    override fun onResume() {
        super.onResume()
        val prefs = Prefs(this)
        fun row(key: String, title: Int, icon: Int, plural: Int, count: Int) = Row(
            key, getString(title),
            if (count == 0) getString(R.string.none_yet) else resources.getQuantityString(plural, count, count), getDrawable(icon),
        )
        show(
            listOf(
                row(APPS, R.string.excluded_apps, R.drawable.ic_apps, R.plurals.apps_count, prefs.excludedApps.size),
                row(SITES, R.string.allowed_sites, R.drawable.ic_allowed, R.plurals.sites_count, prefs.allowedDomains.size),
            ),
            R.string.none_yet,
        )
    }

    override fun onRowClick(row: Row) = open(if (row.key == APPS) AppsActivity::class.java else AllowedActivity::class.java)

    private companion object {
        const val APPS = "apps"
        const val SITES = "sites"
    }
}
