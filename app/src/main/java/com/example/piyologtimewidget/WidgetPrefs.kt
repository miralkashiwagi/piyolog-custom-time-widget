package com.example.piyologtimewidget

import android.content.Context
import java.time.Instant

/**
 * ウィジェットIDごとにURLと表示対象のtype名、および最終取得結果キャッシュを保存する。
 * 現在はtypeを1つだけ保存するため、slot=1を使用する。
 */
object WidgetPrefs {
    private const val PREFS_NAME = "com.example.piyologtimewidget.WidgetPrefs"
    private const val KEY_URL = "appwidget_url_"
    private const val KEY_TYPE = "appwidget_type_" // + "${slot}_${appWidgetId}"
    private const val KEY_CACHE_HAS_DATA = "appwidget_cache_has_"
    private const val KEY_CACHE_LATEST_MILLIS = "appwidget_cache_latest_"
    private const val KEY_CACHE_FETCHED_MILLIS = "appwidget_cache_fetched_"
    private const val NO_RECORD_MILLIS = Long.MIN_VALUE

    data class CachedResult(val latest: Instant?, val fetchedAt: Instant)

    fun saveUrl(context: Context, appWidgetId: Int, url: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL + appWidgetId, url)
            .apply()
    }

    fun loadUrl(context: Context, appWidgetId: Int): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_URL + appWidgetId, null)
    }

    fun saveType(context: Context, appWidgetId: Int, slot: Int, type: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_TYPE + slot + "_" + appWidgetId, type)
            .apply()
    }

    /** 未設定の場合はdefaultValueを返す（未設定時は空文字列） */
    fun loadType(context: Context, appWidgetId: Int, slot: Int, defaultValue: String = ""): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TYPE + slot + "_" + appWidgetId, null) ?: defaultValue
    }

    fun saveCache(context: Context, appWidgetId: Int, latest: Instant?, fetchedAt: Instant) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_CACHE_HAS_DATA + appWidgetId, true)
            .putLong(KEY_CACHE_LATEST_MILLIS + appWidgetId, latest?.toEpochMilli() ?: NO_RECORD_MILLIS)
            .putLong(KEY_CACHE_FETCHED_MILLIS + appWidgetId, fetchedAt.toEpochMilli())
            .apply()
    }

    fun loadCache(context: Context, appWidgetId: Int): CachedResult? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_CACHE_HAS_DATA + appWidgetId, false)) return null
        val fetchedMillis = prefs.getLong(KEY_CACHE_FETCHED_MILLIS + appWidgetId, NO_RECORD_MILLIS)
        if (fetchedMillis == NO_RECORD_MILLIS) return null
        val latestMillis = prefs.getLong(KEY_CACHE_LATEST_MILLIS + appWidgetId, NO_RECORD_MILLIS)
        val latest = if (latestMillis == NO_RECORD_MILLIS) null else Instant.ofEpochMilli(latestMillis)
        return CachedResult(latest = latest, fetchedAt = Instant.ofEpochMilli(fetchedMillis))
    }

    fun clearCache(context: Context, appWidgetId: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_CACHE_HAS_DATA + appWidgetId)
            .remove(KEY_CACHE_LATEST_MILLIS + appWidgetId)
            .remove(KEY_CACHE_FETCHED_MILLIS + appWidgetId)
            .apply()
    }

    fun deleteAll(context: Context, appWidgetId: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        prefs.remove(KEY_URL + appWidgetId)
        for (slot in 1..1) {
            prefs.remove(KEY_TYPE + slot + "_" + appWidgetId)
        }
        prefs.remove(KEY_CACHE_HAS_DATA + appWidgetId)
        prefs.remove(KEY_CACHE_LATEST_MILLIS + appWidgetId)
        prefs.remove(KEY_CACHE_FETCHED_MILLIS + appWidgetId)
        prefs.apply()
    }
}
