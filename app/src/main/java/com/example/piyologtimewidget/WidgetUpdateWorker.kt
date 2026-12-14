package com.example.piyologtimewidget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * ネットワーク接続時にウィジェットデータを取得するWorkManagerワーカー。
 * OSのJobSchedulerに委譲することで、Doze・バッテリーセーバー中の無駄な通信を避け、
 * 通信可能になったタイミングで省電力に更新する。
 */
class WidgetUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val appWidgetId = inputData.getInt(
            KEY_APP_WIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return Result.success()
        }

        val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
        val url = WidgetPrefs.loadUrl(applicationContext, appWidgetId)
        val type = WidgetPrefs.loadType(applicationContext, appWidgetId, slot = 1, defaultValue = "")

        if (url.isNullOrEmpty()) {
            WidgetProviderSmall.renderUnconfigured(applicationContext, appWidgetManager, appWidgetId, type)
            return Result.success()
        }

        return try {
            val json = TrackerCore.fetchJson(url)
            val latest = TrackerCore.findLatestByType(json, type)
            val fetchedAt = Instant.now()
            WidgetPrefs.saveCache(applicationContext, appWidgetId, latest, fetchedAt)
            WidgetProviderSmall.renderSuccess(
                applicationContext,
                appWidgetManager,
                appWidgetId,
                type,
                latest,
                fetchedAt
            )
            Result.success()
        } catch (e: Exception) {
            WidgetProviderSmall.renderFailure(
                applicationContext,
                appWidgetManager,
                appWidgetId,
                type,
                e
            )
            val shouldRetry = TrackerCore.isRetryableError(e) &&
                !WidgetProviderSmall.isPowerSaveMode(applicationContext) &&
                runAttemptCount < MAX_RETRY_COUNT
            if (shouldRetry) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        const val KEY_APP_WIDGET_ID = "app_widget_id"
        private const val MAX_RETRY_COUNT = 3
        private const val BACKOFF_DELAY_SECONDS = 30L

        private fun uniqueWorkName(appWidgetId: Int): String = "widget_update_$appWidgetId"

        fun enqueue(context: Context, appWidgetId: Int) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<WidgetUpdateWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_APP_WIDGET_ID to appWidgetId))
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_DELAY_SECONDS,
                    TimeUnit.SECONDS
                )
                .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueWorkName(appWidgetId), ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context, appWidgetId: Int) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(uniqueWorkName(appWidgetId))
        }
    }
}
