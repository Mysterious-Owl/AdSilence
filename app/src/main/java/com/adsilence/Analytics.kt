package com.adsilence

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Name and icon for an app key stored in [Usage]. */
class AppInfo(val label: String, val icon: Drawable?) {
    companion object {
        fun of(context: Context, app: String): AppInfo {
            val pm = context.packageManager
            return when (app) {
                Stats.SYSTEM_APP -> AppInfo(context.getString(R.string.app_system), pm.defaultActivityIcon)
                Stats.UNKNOWN_APP -> AppInfo(context.getString(R.string.app_unknown), pm.defaultActivityIcon)
                else -> try {
                    val info = pm.getApplicationInfo(app, 0)
                    AppInfo(info.loadLabel(pm).toString(), info.loadIcon(pm))
                } catch (_: PackageManager.NameNotFoundException) {
                    AppInfo(app, pm.defaultActivityIcon) // uninstalled since
                }
            }
        }
    }
}

private fun Context.summary(count: Usage.Count): String {
    val percent = if (count.total == 0L) 0 else (count.blocked * 100.0 / count.total).roundToInt()
    return getString(R.string.usage_summary, formatNumber(count.total), formatNumber(count.blocked), percent)
}

class AnalyticsActivity : ListScreen(R.string.app_activity, R.string.usage_hint) {
    private val infos = HashMap<String, AppInfo>() // used on the loader thread only
    private val loader = Executors.newSingleThreadExecutor()
    private var days = 1
    private lateinit var swipe: Swipe

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<RadioGroup>(R.id.periods).apply {
            visibility = View.VISIBLE
            setOnCheckedChangeListener { _, id ->
                days = when (id) {
                    R.id.period_week -> 7
                    R.id.period_month -> Stats.KEEP_DAYS
                    else -> 1
                }
                refresh()
            }
        }
        swipe = Swipe(findViewById(R.id.page), ::canMove, ::move)
        findViewById<TextView>(R.id.legend).apply {
            visibility = View.VISIBLE
            text = SpannableStringBuilder()
                .append("■ ", ForegroundColorSpan(getColor(R.color.accent)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                .append(getString(R.string.legend_blocked))
                .append("■ ", ForegroundColorSpan(getColor(R.color.bar_allowed)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                .append(getString(R.string.legend_allowed))
        }
        findViewById<Button>(R.id.toolbar_action).apply {
            visibility = View.VISIBLE
            setText(R.string.clear)
            setOnClickListener { confirmClear() }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (swipe.handle(event)) {
            if (swipe.justStarted) { // the list below must not also see a tap or a scroll
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    private val periods get() = findViewById<RadioGroup>(R.id.periods)
    private fun neighbour(step: Int) = periods.run { getChildAt(indexOfChild(findViewById(checkedRadioButtonId)) + step) }
    private fun canMove(step: Int) = neighbour(step) != null
    private fun move(step: Int) {
        neighbour(step)?.let { periods.check(it.id) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        loader.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        val usage = Stats.lastDays(days)
        findViewById<TextView>(R.id.summary).apply {
            visibility = View.VISIBLE
            text = summary(usage.values.total())
        }
        findViewById<TextView>(R.id.hint).text =
            getString(R.string.usage_hint_total, getString(R.string.usage_hint), formatNumber(Stats.blockedTotal))
        loader.execute {
            val busiest = usage.values.maxOfOrNull { it.total } ?: 1
            val rows = usage.entries.sortedByDescending { it.value.total }.map { (app, c) ->
                val info = infos.getOrPut(app) { AppInfo.of(this, app) }
                Row(
                    app, info.label, getString(R.string.usage_row, formatNumber(c.total), formatNumber(c.blocked)), info.icon,
                    bar = Bar((c.blocked * 1000 / busiest).toInt(), (c.total * 1000 / busiest).toInt()),
                )
            }
            runOnUiThread { show(rows, R.string.usage_empty) }
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_title)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                Stats.clear(this)
                refresh()
            }
            .show()
    }

    override fun onRowClick(row: Row) {
        startActivity(Intent(this, AppDetailActivity::class.java).putExtra(AppDetailActivity.APP, row.key))
    }
}

/** What one app has been contacting, plus a switch to leave it alone. */
class AppDetailActivity : ListScreen(R.string.app_activity, R.string.detail_hint) {
    private lateinit var app: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = intent.getStringExtra(APP) ?: return finish()
        findViewById<TextView>(R.id.title).text = AppInfo.of(this, app).label
        if (app != Stats.SYSTEM_APP && app != Stats.UNKNOWN_APP) {
            findViewById<Button>(R.id.action).apply {
                visibility = View.VISIBLE
                setOnClickListener {
                    val prefs = Prefs(context)
                    prefs.excludedApps = toggled(prefs.excludedApps, app)
                    AdVpnService.restartIfRunning(context)
                    refresh()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val count = Stats.lastDays(Stats.KEEP_DAYS)[app] ?: Usage.Count()
        findViewById<TextView>(R.id.summary).apply {
            visibility = View.VISIBLE
            text = summary(count)
        }
        findViewById<Button>(R.id.action)
            .setText(if (app in Prefs(this).excludedApps) R.string.include_app else R.string.exclude_app)
        show(
            Stats.recentFor(app).map {
                val state = when {
                    it.blocked && Filter.isAllowed(it.domain) -> getString(R.string.allowed_now)
                    it.blocked -> getString(R.string.domain_blocked, it.count)
                    else -> getString(R.string.domain_allowed, it.count)
                }
                Row(it.domain, it.domain, state)
            },
            R.string.detail_empty,
        )
    }

    override fun onRowClick(row: Row) {
        val wasBlocked = Stats.recentFor(app).any { it.domain == row.key && it.blocked }
        if (wasBlocked || row.key in Prefs(this).allowedDomains) changeAllowed(row.key, ::refresh)
    }

    companion object {
        const val APP = "app"
    }
}
