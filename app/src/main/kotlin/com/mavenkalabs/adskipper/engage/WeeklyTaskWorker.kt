package com.mavenkalabs.adskipper.engage

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mavenkalabs.adskipper.MainActivity
import com.mavenkalabs.adskipper.R
import com.mavenkalabs.adskipper.service.AdSkipperService
import kotlin.time.Duration.Companion.days

class WeeklyTaskWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val CHANNEL_ID = "engagement_channel"
    }


    override suspend fun doWork(): Result {
        if (!isAccessibilityServiceEnabled(applicationContext)) {
            return Result.success()
        }

        UsageDataManager.init(applicationContext)

        checkExperimentalFeatures(applicationContext)

        UsageDataManager.takeSnapshot()
        createSummaryChannel(applicationContext)
        showSummaryNotification(applicationContext)

        return Result.success()
    }

    private fun checkExperimentalFeatures(context: Context) {
        val prefManager = PreferenceManager.getDefaultSharedPreferences(context)
        ExperimentalFeature.entries.forEach {
            val featureKey = "${ UsageDataManager.EXPERIMENTAL_FEATURE_ENABLED_ON_PREFIX}${it.name}".lowercase()
            if (prefManager.getBoolean(featureKey, false)) {
                val enabledOnKey = "$featureKey${UsageDataManager.EXPERIMENTAL_FEATURE_ENABLED_ON_SUFFIX}".lowercase()
                val enabledOn = prefManager.getLong(enabledOnKey, Long.MAX_VALUE)
                if (enabledOn <= (System.currentTimeMillis() - (7*UsageDataManager.EXPERIMENTAL_FEATURE_USAGE_LIFE_WEEKS.days.inWholeMilliseconds))) {
                    prefManager.edit {
                        putBoolean(featureKey, false)
                    }
                }
            }
        }
    }

    private fun createSummaryChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.label_engagement_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.label_engagement_desc)
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun showSummaryNotification(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            2001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(context.getString(R.string.label_engagement_notif_title))
            .setContentText(context.getString(R.string.label_engagement_notif_desc))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true) 
            .build()

        NotificationManagerCompat.from(context).notify(2001, notification)
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedComponent = ComponentName(context, AdSkipperService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expectedComponent, ignoreCase = true) }
    }
}
