package com.adsilence

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import java.util.concurrent.TimeUnit

const val TAG = "AdSilence"

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Filter.load(this)
        Stats.load(this)
        // After an app update changes the compiled format, rebuild it from the saved lists.
        if (Filter.size == 0 && ListUpdater.hasSavedLists(this)) ListUpdater.rebuildInBackground(this)
        if (ListUpdater.hasMissingLists(this)) UpdateJob.fetchMissing(this)
        UpdateJob.schedule(this)
    }
}

/** Brings protection back after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        val wanted = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> prefs.enabled && prefs.startOnBoot
            Intent.ACTION_MY_PACKAGE_REPLACED -> prefs.enabled
            else -> false
        }
        if (wanted && VpnService.prepare(context) == null) AdVpnService.startAgain(context)
    }
}

/** Refreshes the lists daily on Wi-Fi, or on mobile data once they are several days old. */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (Prefs(this).startOnBoot) AdVpnService.recover(this)
        val fetchMissing = params.jobId == MISSING_ID
        if (ListUpdater.updating) {
            if (fetchMissing) jobFinished(params, true) // try again later
            return false
        }
        val age = System.currentTimeMillis() - Prefs(this).lastUpdate
        val metered = getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        if (!fetchMissing && metered && age < TimeUnit.DAYS.toMillis(4)) return false
        Thread {
            ListUpdater.update(this)
            jobFinished(params, fetchMissing && ListUpdater.hasMissingLists(this))
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val ID = 1
        private const val MISSING_ID = 2

        /**
         * As a job, because Android may deny network access to an app that was just updated. The
         * job starts once there is a connection it may use, and is retried if it fails.
         */
        fun fetchMissing(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(MISSING_ID, ComponentName(context, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build(),
            )
        }

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID)?.isRequireBatteryNotLow == true) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
