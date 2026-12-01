package com.mavenkalabs.adskipper.handler.impl

import android.accessibilityservice.AccessibilityService
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.preference.PreferenceManager
import com.mavenkalabs.adskipper.R
import com.mavenkalabs.adskipper.engage.UsageDataManager
import com.mavenkalabs.adskipper.handler.EventHandler
import com.mavenkalabs.adskipper.rules.BaseRule
import com.mavenkalabs.adskipper.util.AppLog
import java.util.concurrent.atomic.AtomicReference

class MuteHandler(service: AccessibilityService, rule: BaseRule): EventHandler(service, rule)  {
    private var muteAdsPref = false
    private var alreadyMuted = false
    private var prefChangeListener : AtomicReference<OnSharedPreferenceChangeListener>?
    private var preferences = PreferenceManager.getDefaultSharedPreferences(service.applicationContext)

    init {
        muteAdsPref = preferences.getBoolean(service.getString(R.string.pref_key_mute_ads), true)

        preferences.registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener { p: SharedPreferences?, key: String? ->
            if (key == service.getString(R.string.pref_key_mute_ads)) {
                muteAdsPref = p!!.getBoolean(key, false)
            }
        }.also { prefChangeListener = AtomicReference(it) })
    }


    override fun handle(event: AccessibilityEvent, rootNode: AccessibilityNodeInfo) {
        rule?:return

        if (muteAdsPref) {
            val conditionSatisfied = rule.apply(rootNode).isPassed

            if (conditionSatisfied) {
                if (!alreadyMuted) {
                    toggleMute(true)
                    alreadyMuted = true
                    AppLog.d(TAG, "Muted volume")
                    AppLog.logAccessibilityEvent(rootNode, AppLog.EventType.AD)
                    UsageDataManager.logAd()
                }
            } else {
                if (alreadyMuted) {
                    toggleMute(false)
                    alreadyMuted = false
                    AppLog.d(TAG, "Unmuted volume")
                }
            }
        }
    }

    override fun close() {
        if (alreadyMuted) {
            toggleMute(false)
        }

        prefChangeListener?.get()?.let {
            preferences.unregisterOnSharedPreferenceChangeListener(it)
        }

        prefChangeListener = null
    }

    companion object {
        private val TAG: String = MuteHandler::class.java.getName()
    }
}