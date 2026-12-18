package com.mavenkalabs.adskipper.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

object FeedbackHelper {

    private const val FORM_URL = "https://docs.google.com/forms/d/e/1FAIpQLSf5jCU28IALvQPiekdV-e4t26HJzDuJL8PjXYecBSwM6lQZ4Q/viewform"

    private const val ENTRY_APP_VERSION = "entry.2137635374"
    private const val ENTRY_DEVICE_INFO = "entry.272130563"

    fun openFeedbackForm(context: Context, appVersion: String) {
        val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"

        val uri = FORM_URL.toUri().buildUpon()
            .appendQueryParameter("usp", "pp_url")
            .appendQueryParameter(ENTRY_APP_VERSION, appVersion)
            .appendQueryParameter(ENTRY_DEVICE_INFO, deviceInfo)
            .build()

        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, uri)
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: Exception) {
                Toast.makeText(context, "No browser found to open feedback form.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
