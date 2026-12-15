package com.mavenkalabs.adskipper.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.os.UserManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import com.mavenkalabs.adskipper.MainActivity
import com.mavenkalabs.adskipper.R
import com.mavenkalabs.adskipper.engage.StatsSummaryWorker
import com.mavenkalabs.adskipper.engage.UsageDataManager
import com.mavenkalabs.adskipper.handler.EventHandler
import com.mavenkalabs.adskipper.handler.impl.ClickHandler
import com.mavenkalabs.adskipper.handler.impl.MuteHandler
import com.mavenkalabs.adskipper.handler.impl.ScreenshottingHandler
import com.mavenkalabs.adskipper.rules.RulesParser
import com.mavenkalabs.adskipper.util.AppLog
import com.mavenkalabs.adskipper.util.ServiceFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.days

@SuppressLint("AccessibilityPolicy")
class AdSkipperService : AccessibilityService() {
    private lateinit var eventHandlers : MutableMap<String, List<EventHandler>>

    private lateinit var prefChangeListener : AtomicReference<OnSharedPreferenceChangeListener>

    private val hasPendingWork = AtomicBoolean(false)
    private var isUnlockReceiverRegistered = false

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_UNLOCKED) {
                flushPendingWork()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val eventPkgName =
            (if (event.packageName != null) event.packageName.toString() else null)
        eventPkgName?:return

        try {
            eventHandlers[eventPkgName]?.forEach {
                it.handle(event, rootInActiveWindow)
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Unexpected error", e)
        }
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: Intent?): Boolean {
        eventHandlers.forEach { (_, handlers) ->
            handlers.forEach { it.close() }
        }

        ServiceFactory.getWorkManager(this).cancelUniqueWork(SUMMARY_WORK_NAME)

        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener.get())

        return true
    }


    private fun flushPendingWork() {
        if (isUserUnlocked() && hasPendingWork.compareAndSet(true, false)) {
            scheduleWeeklySummary()
        }
    }

    private fun isUserUnlocked(): Boolean {
        val userManager = getSystemService(USER_SERVICE) as? UserManager
        return userManager?.isUserUnlocked == true
    }

    private fun registerUnlockReceiver() {
        if (isUnlockReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isUnlockReceiverRegistered = true
    }

    override fun onDestroy() {
        if (isUnlockReceiverRegistered) {
            unregisterReceiver(unlockReceiver)
            isUnlockReceiverRegistered = false
        }
        super.onDestroy()
    }

    public override fun onServiceConnected() {
        super.onServiceConnected()

        UsageDataManager.init(applicationContext)

        registerUnlockReceiver()
        scheduleWeeklySummary()

        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        if (prefs.getBoolean(getString(R.string.pref_key_enable_logging), false)) AppLog.enable() else AppLog.disable()
        prefs.registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener { p: SharedPreferences?, key: String? ->
            if (key == getString(R.string.pref_key_settings_tv_support)) {
                val lastEnabled = prefs.getLong(getString(R.string.pref_key_experimental_tv_support_enabled_on), 0)
                if (p!!.getBoolean(key, false) && (lastEnabled + 60.days.inWholeMilliseconds) > System.currentTimeMillis()) {
                    eventHandlers["com.google.android.youtube.tv"] = listOf(ScreenshottingHandler(this@AdSkipperService))
                } else {
                    eventHandlers.remove("com.google.android.youtube.tv")
                }
            }
        }.also { prefChangeListener = AtomicReference(it) })

        val rulesParser = RulesParser()
        eventHandlers = buildMap {
            put ("com.google.android.youtube", listOf(
                MuteHandler(
                    this@AdSkipperService, rulesParser.orRules(
                        *listOf(
                            "player_learn_more_button",
                            "ad_progress_text",
                            "modern_miniplayer_ad_badge",
                            "ad_badge&!collapsible_ad_cta_overlay_container"
                        ).map
                        { rulesParser.parse(it, "com.google.android.youtube") }
                            .toTypedArray())),
                ClickHandler(
                    this@AdSkipperService, rulesParser.orRules(
                        *listOf(
                            "skip_ad_button",
                            "modern_miniplayer_skip_ad_button",
                            "overflow_button&expanded_cta_buttons&!player_learn_more_button",
                            "list_item_text[1]&_ruleid_no_recent_user_click,2000"
                        ).map
                        { rulesParser.parse(it, "com.google.android.youtube") }
                            .toTypedArray())),
            ))

            put("com.google.android.apps.youtube.music", listOf(
                MuteHandler(
                    this@AdSkipperService, rulesParser.orRules(
                        *listOf(
                            "player_learn_more_button",
                            "ad_progress_text"
                        ).map
                        {
                            rulesParser.parse(
                                it,
                                "com.google.android.apps.youtube.music"
                            )
                        }.toTypedArray()
                    )
                ),
                ClickHandler(
                    this@AdSkipperService, rulesParser.orRules(
                        *listOf(
                            "skip_ad_button",
                            "snackbar_action&_ruleid_no_recent_user_click,10000"
                        ).map
                        {
                            rulesParser.parse(
                                it,
                                "com.google.android.apps.youtube.music"
                            )
                        }.toTypedArray()
                    )
                ),
            ))

            if (prefs.getBoolean(getString(R.string.pref_key_settings_tv_support), false) &&
                (prefs.getLong(getString(R.string.pref_key_experimental_tv_support_enabled_on), 0) + 60.days.inWholeMilliseconds) > System.currentTimeMillis())
                put("com.google.android.youtube.tv", listOf(ScreenshottingHandler(this@AdSkipperService))
            )
        }.toMutableMap()


        // send back to main activity
        val requestTime = prefs.getLong(getString(R.string.pref_key_settings_nav_ts), 0L)
        val isRecentUserRequest = (System.currentTimeMillis() - requestTime) < APP_ENABLE_DELAY_INTERVAL

        if (isRecentUserRequest) {
            prefs.edit {
                remove(getString(R.string.pref_key_settings_nav_ts))
            }

            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_REQUEST_NOTIFICATIONS", true)
            }

            startActivity(intent)
        }
    }

    private fun scheduleWeeklySummary() {
        if (!isUserUnlocked()) {
            hasPendingWork.set(true)
            return
        }

        hasPendingWork.set(false)
        val workRequest = PeriodicWorkRequestBuilder<StatsSummaryWorker>(
            repeatInterval = SUMMARY_NOTIF_INTERVAL,
            repeatIntervalTimeUnit = TimeUnit.DAYS
        )
            .setInitialDelay(SUMMARY_NOTIF_INTERVAL, TimeUnit.DAYS)
            .build()

        ServiceFactory.getWorkManager(applicationContext).enqueueUniquePeriodicWork(
            SUMMARY_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            workRequest
        )
    }

    companion object {

        const val APP_ENABLE_DELAY_INTERVAL: Long = 2*60*1000L

        const val SUMMARY_NOTIF_INTERVAL = 7L // days

        const val SUMMARY_WORK_NAME = "stats_summary_work"

        private val TAG: String = AdSkipperService::class.java.getName()
    }
}
