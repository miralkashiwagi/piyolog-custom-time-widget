package com.example.piyologtimewidget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * OS標準のJobSchedulerを使ってネットワーク接続時にウィジェットを更新するJobService。
 * WorkManagerを使わないことで、コンポーネント有効/無効切替に伴うACTION_PACKAGE_CHANGED
 * （ホーム画面・ウィジェットの再描画ループや点滅）を発生させずに省電力な更新を行う。
 */
class WidgetUpdateJobService : JobService() {

    private val runningTasks = ConcurrentHashMap<Int, Future<*>>()

    override fun onStartJob(params: JobParameters): Boolean {
        val appWidgetId = params.extras.getInt(
            KEY_APP_WIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return false
        }

        val appContext = applicationContext
        val appWidgetManager = AppWidgetManager.getInstance(appContext)
        val url = WidgetPrefs.loadUrl(appContext, appWidgetId)
        val type = WidgetPrefs.loadType(appContext, appWidgetId, slot = 1, defaultValue = "")

        if (url.isNullOrEmpty()) {
            WidgetProviderSmall.renderUnconfigured(appContext, appWidgetManager, appWidgetId, type)
            return false
        }

        if (WidgetProviderSmall.isPowerSaveMode(appContext)) {
            return false
        }

        val future = executor.submit {
            var needsReschedule = false
            try {
                val json = TrackerCore.fetchJson(url)
                val latest = TrackerCore.findLatestByType(json, type)
                val fetchedAt = Instant.now()
                WidgetPrefs.saveCache(appContext, appWidgetId, latest, fetchedAt)
                retryCounts.remove(appWidgetId)
                WidgetProviderSmall.renderSuccess(
                    appContext,
                    appWidgetManager,
                    appWidgetId,
                    type,
                    latest,
                    fetchedAt
                )
            } catch (e: Exception) {
                WidgetProviderSmall.renderFailure(
                    appContext,
                    appWidgetManager,
                    appWidgetId,
                    type,
                    e
                )
                val attempts = retryCounts.merge(appWidgetId, 1, Int::plus) ?: 1
                needsReschedule = TrackerCore.isRetryableError(e) &&
                    !WidgetProviderSmall.isPowerSaveMode(appContext) &&
                    attempts <= MAX_RETRY_COUNT
                if (!needsReschedule) {
                    retryCounts.remove(appWidgetId)
                }
            } finally {
                runningTasks.remove(params.jobId)
                jobFinished(params, needsReschedule)
            }
        }
        runningTasks[params.jobId] = future
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningTasks.remove(params.jobId)?.cancel(true)
        return !WidgetProviderSmall.isPowerSaveMode(applicationContext)
    }

    companion object {
        private const val KEY_APP_WIDGET_ID = "app_widget_id"
        private const val JOB_ID_BASE = 10000
        private const val MAX_RETRY_COUNT = 3
        private const val BACKOFF_DELAY_MS = 30_000L

        private val executor = Executors.newCachedThreadPool()
        private val retryCounts = ConcurrentHashMap<Int, Int>()

        private fun jobIdFor(appWidgetId: Int): Int = JOB_ID_BASE + appWidgetId

        fun schedule(context: Context, appWidgetId: Int) {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            retryCounts.remove(appWidgetId)

            val extras = PersistableBundle().apply {
                putInt(KEY_APP_WIDGET_ID, appWidgetId)
            }
            val jobInfo = JobInfo.Builder(
                jobIdFor(appWidgetId),
                ComponentName(appContext, WidgetUpdateJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(BACKOFF_DELAY_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setExtras(extras)
                .build()

            scheduler.schedule(jobInfo)
        }

        fun cancel(context: Context, appWidgetId: Int) {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            retryCounts.remove(appWidgetId)
            scheduler.cancel(jobIdFor(appWidgetId))
        }
    }
}
