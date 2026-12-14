package com.example.piyologtimewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.widget.RemoteViews
import java.time.Instant
import java.util.concurrent.Executors

class WidgetProviderSmall : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.example.piyologtimewidget.ACTION_REFRESH_SMALL"
        private const val IMMEDIATE_TIMEOUT_MS = 4000
        private val executor = Executors.newCachedThreadPool()

        private fun buildBaseViews(context: Context, appWidgetId: Int, type: String): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_small)

            val refreshIntent = Intent(context, WidgetProviderSmall::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, appWidgetId, refreshIntent, flags
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            val configureIntent = Intent(context, WidgetConfigureSmallActivity::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val configurePendingIntent = PendingIntent.getActivity(
                context, appWidgetId, configureIntent, flags
            )
            views.setOnClickPendingIntent(R.id.settings_button, configurePendingIntent)

            views.setTextViewText(R.id.label_text, type.ifBlank { "ぴよログAPI" })
            return views
        }

        fun renderUnconfigured(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            type: String
        ) {
            val views = buildBaseViews(context, appWidgetId, type)
            views.setTextViewText(R.id.time_ago_text, "URL未設定")
            views.setTextViewText(R.id.updated_text, "タップして設定")
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun renderSuccess(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            type: String,
            latest: Instant?,
            fetchedAt: Instant
        ) {
            val views = buildBaseViews(context, appWidgetId, type)
            views.setTextViewText(R.id.time_ago_text, TrackerCore.formatResult(latest))
            views.setTextViewText(R.id.updated_text, "取得 ${TrackerCore.formatClock(fetchedAt)}")
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun renderCached(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            type: String,
            cache: WidgetPrefs.CachedResult,
            statusNote: String? = null
        ) {
            val views = buildBaseViews(context, appWidgetId, type)
            views.setTextViewText(R.id.time_ago_text, TrackerCore.formatResult(cache.latest))
            val baseLabel = "取得 ${TrackerCore.formatClock(cache.fetchedAt)}"
            val updatedLabel = if (statusNote.isNullOrEmpty()) baseLabel else "$baseLabel ($statusNote)"
            views.setTextViewText(R.id.updated_text, updatedLabel)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun renderLoading(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            type: String
        ) {
            val views = buildBaseViews(context, appWidgetId, type)
            val cache = WidgetPrefs.loadCache(context, appWidgetId)
            if (cache != null) {
                views.setTextViewText(R.id.time_ago_text, TrackerCore.formatResult(cache.latest))
                views.setTextViewText(R.id.updated_text, "更新中...")
            } else {
                views.setTextViewText(R.id.time_ago_text, "更新中...")
                views.setTextViewText(R.id.updated_text, "")
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun renderFailure(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            type: String,
            error: Throwable
        ) {
            val powerSave = isPowerSaveMode(context)
            val connected = isNetworkConnected(context)
            val retryable = TrackerCore.isRetryableError(error)

            val cache = WidgetPrefs.loadCache(context, appWidgetId)
            if (cache != null) {
                val note = when {
                    powerSave && retryable -> "省電力"
                    !connected && retryable -> "オフライン"
                    retryable -> "未更新"
                    else -> "エラー"
                }
                renderCached(context, appWidgetManager, appWidgetId, type, cache, note)
                return
            }

            val views = buildBaseViews(context, appWidgetId, type)
            views.setTextViewText(R.id.time_ago_text, "取得失敗")
            val detail = when {
                powerSave && retryable -> "省電力モード中"
                !connected && retryable -> "オフライン"
                else -> error.message ?: "エラー"
            }
            views.setTextViewText(R.id.updated_text, detail)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        /**
         * 定期更新用: まずキャッシュで経過時間を即座に再計算して表示し、
         * 実際の通信はWorkManager（ネットワーク接続制約付き）に委譲する。
         * バッテリーセーバーON時はOSにバックグラウンド通信が遮断されるため、
         * 無駄な通信・リトライを避けてキャッシュの再計算表示のみ行う。
         */
        fun scheduleUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val url = WidgetPrefs.loadUrl(context, appWidgetId)
            val type = WidgetPrefs.loadType(context, appWidgetId, slot = 1, defaultValue = "")
            if (url.isNullOrEmpty()) {
                renderUnconfigured(context, appWidgetManager, appWidgetId, type)
                return
            }

            val powerSave = isPowerSaveMode(context)
            val cache = WidgetPrefs.loadCache(context, appWidgetId)
            if (cache != null) {
                val note = when {
                    powerSave -> "省電力"
                    !isNetworkConnected(context) -> "オフライン"
                    else -> null
                }
                renderCached(context, appWidgetManager, appWidgetId, type, cache, note)
            }

            if (!powerSave) {
                WidgetUpdateJobService.schedule(context, appWidgetId)
            }
        }

        /**
         * 手動タップ・設定保存直後用: 即座に通信を試行し、
         * オフラインや一時エラーで失敗した場合はキャッシュを維持しつつWorkManagerに自動再取得を予約する。
         */
        fun refreshImmediate(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            pendingResult: PendingResult? = null
        ) {
            val appContext = context.applicationContext
            val url = WidgetPrefs.loadUrl(appContext, appWidgetId)
            val type = WidgetPrefs.loadType(appContext, appWidgetId, slot = 1, defaultValue = "")
            if (url.isNullOrEmpty()) {
                renderUnconfigured(appContext, appWidgetManager, appWidgetId, type)
                pendingResult?.finish()
                return
            }

            renderLoading(appContext, appWidgetManager, appWidgetId, type)

            executor.execute {
                try {
                    val json = TrackerCore.fetchJson(
                        urlString = url,
                        connectTimeoutMs = IMMEDIATE_TIMEOUT_MS,
                        readTimeoutMs = IMMEDIATE_TIMEOUT_MS
                    )
                    val latest = TrackerCore.findLatestByType(json, type)
                    val fetchedAt = Instant.now()
                    WidgetPrefs.saveCache(appContext, appWidgetId, latest, fetchedAt)
                    renderSuccess(appContext, appWidgetManager, appWidgetId, type, latest, fetchedAt)
                } catch (e: Exception) {
                    renderFailure(appContext, appWidgetManager, appWidgetId, type, e)
                    if (TrackerCore.isRetryableError(e) && !isPowerSaveMode(appContext)) {
                        WidgetUpdateJobService.schedule(appContext, appWidgetId)
                    }
                } finally {
                    pendingResult?.finish()
                }
            }
        }

        internal fun isPowerSaveMode(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return pm?.isPowerSaveMode == true
        }

        private fun isNetworkConnected(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(network) ?: return false
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            scheduleUpdate(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val appWidgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            )
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val pendingResult = goAsync()
                refreshImmediate(
                    context,
                    AppWidgetManager.getInstance(context),
                    appWidgetId,
                    pendingResult
                )
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            WidgetUpdateJobService.cancel(context, appWidgetId)
            WidgetPrefs.deleteAll(context, appWidgetId)
        }
    }
}
