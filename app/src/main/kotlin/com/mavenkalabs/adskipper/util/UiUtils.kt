package com.mavenkalabs.adskipper.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

internal object UiUtils {
    fun isTV(context: Context) : Boolean {
        val pm = context.packageManager
        val hasTvFeature = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
                pm.hasSystemFeature("com.google.android.tv")

        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

        return isTvMode || hasTvFeature
    }
}