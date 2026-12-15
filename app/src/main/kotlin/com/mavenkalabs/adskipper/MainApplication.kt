package com.mavenkalabs.adskipper

import android.app.Application
import androidx.work.Configuration
import androidx.preference.PreferenceManager
import com.google.firebase.analytics.FirebaseAnalytics
import com.mavenkalabs.adskipper.util.ProUtils.Companion.initPurchases


class MainApplication: Application(), Configuration.Provider {
    override fun onCreate() {
        super.onCreate()

        val isOptedIn = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .getBoolean(getString(R.string.pref_key_settings_tv_support), false)

        FirebaseAnalytics.getInstance(this).setAnalyticsCollectionEnabled(isOptedIn)

        initPurchases(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
