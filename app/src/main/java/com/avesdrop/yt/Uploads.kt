package com.avesdrop.yt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

fun scheduleChecks(context: Context) {
    val request = PeriodicWorkRequestBuilder<UploadWorker>(12, TimeUnit.HOURS).setConstraints(online).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("uploads", ExistingPeriodicWorkPolicy.KEEP, request)
}

fun checkNow(context: Context) {
    val request = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(online).build()
    WorkManager.getInstance(context).enqueueUniqueWork("uploads-now", ExistingWorkPolicy.KEEP, request)
}

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val library = context.getSharedPreferences("library", Context.MODE_PRIVATE)
        val channels = JSONObject(library.getString("channels", "{}")!!)
        val known = context.getSharedPreferences("notify", Context.MODE_PRIVATE)
        val lines = mutableListOf<String>()
        for (url in channels.keys()) {
            val found = runCatching { Engine.uploads(url) }.getOrNull().orEmpty() +
                runCatching { Engine.shorts(url) }.getOrNull().orEmpty()
            if (found.isEmpty()) continue
            val before = known.getStringSet(url, null)
            // The first check of a channel only records what is already there.
            if (before != null) {
                found.filter { it.url !in before }.forEach { lines += "${channels.getString(url)}: ${it.name}" }
            }
            known.edit().putStringSet(url, before.orEmpty() + found.map { it.url }).apply()
        }
        if (lines.isNotEmpty()) notify(context, lines)
        Result.success()
    }

    private fun notify(context: Context, lines: List<String>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("uploads", "New uploads", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, "uploads")
            .setSmallIcon(R.drawable.ic_upload)
            .setContentTitle("${lines.size} new from your channels")
            .setContentText(lines.first())
            .setStyle(Notification.BigTextStyle().bigText(lines.take(8).joinToString("\n")))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(100, notification)
    }
}
