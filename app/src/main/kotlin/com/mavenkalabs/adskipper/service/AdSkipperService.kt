package com.mavenkalabs.adskipper.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.UserManager
import android.view.WindowManager
import android.view.WindowMetrics
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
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
import kotlin.collections.contains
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

    private var voiceEngineStarterJob : Job? = null

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> stopVoiceInteractionEngine()
                Intent.ACTION_SCREEN_ON -> {
                    if (voiceEngineStarterJob?.isActive == true) return

                    voiceEngineStarterJob = CoroutineScope(Dispatchers.IO).launch {
                        startVoiceInteractionEngine()
                    }
                }
            }
        }
    }
    @Volatile private var isVoiceEngineStarted = false

    private var currentPackageName: String? = null

    private val ignoredSystemPackages = setOf(
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller"
    )

    private var audioDucker : AudioDucker? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val eventPkgName =
            (if (event.packageName != null) event.packageName.toString() else null)
        eventPkgName?:return

        try {
            checkWindowInFocus(event)

            eventHandlers[eventPkgName]?.forEach {
                it.handle(event, rootInActiveWindow)
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Unexpected error", e)
        }
    }

    private fun checkWindowInFocus(event: AccessibilityEvent?) {
        event ?: return

        if (shouldCheckActiveWindow(event)) {
            val activePackage = resolveActiveAppPackage() ?: return

            if (activePackage !in ignoredSystemPackages && activePackage != currentPackageName) {
                currentPackageName = activePackage

                if (!(packageClickRules.get()?.contains(currentPackageName)
                        ?: false) && !(packageMuteRules.get()?.contains(currentPackageName)
                        ?: false)
                ) {
                    stopVoiceInteractionEngine()
                } else {
                    startVoiceInteractionEngine()
                }
            }
        }
    }

    private fun resolveActiveAppPackage(): String? {
        val currentWindows = windows ?: return null

        // 1. Look for the active or focused window that is specifically an APPLICATION
        val targetWindow = currentWindows.firstOrNull { window ->
            window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    (window.isActive || window.isFocused)
        } ?: currentWindows
            // 2. Fallback: if a system window temporarily holds focus (e.g., notification shade),
            // find the highest-layer visible application window underneath it
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }

        val rootNode = targetWindow?.root ?: return null
        val packageName = rootNode.packageName?.toString()

        return packageName
    }

    private fun shouldCheckActiveWindow(event: AccessibilityEvent): Boolean {
        return when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> true
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val changes = event.windowChanges
                    (changes and AccessibilityEvent.WINDOWS_CHANGE_ACTIVE) != 0 ||
                            (changes and AccessibilityEvent.WINDOWS_CHANGE_FOCUSED) != 0
                } else {
                    true
                }
            }
            else -> false
        }
    }


    private fun performSwipe(up: Boolean = false) {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val screenWidth: Int
        val screenHeight: Int

        // 1. Resolve screen metrics safely across varying Android SDK baselines
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowMetrics: WindowMetrics = windowManager.currentWindowMetrics
            val bounds: Rect = windowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            // Legacy metric gathering fallback for older engine baselines
            val displayMetrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(displayMetrics)
            screenWidth = displayMetrics.widthPixels
            screenHeight = displayMetrics.heightPixels
        }
        // 1. Establish structural coordinates based on screen bounds
        val startX = screenWidth / 2f
        val startY = if (up) screenHeight * 0.8f else screenHeight * 0.2f // Start 80% down the screen
        val endX = screenWidth / 2f
        val endY = if (up) screenHeight * 0.2f else screenHeight * 0.8f   // End 20% down from the top

        // 2. Map out the linear trajectory path
        val swipePath = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        /*
         * 3. Construct the Gesture Stroke
         * Parameter 1: The drawn path trajectory
         * Parameter 2: Start delay in milliseconds (0 means execute instantly)
         * Parameter 3: Stroke duration in milliseconds (300ms is standard for a quick swipe)
         */
        val strokeDescription = StrokeDescription(swipePath, 0, 300)

        // 4. Build the immutable gesture manifest
        val gestureBuilder = GestureDescription.Builder().apply {
            addStroke(strokeDescription)
        }
        val gestureDescription = gestureBuilder.build()

        // 5. Fire the gesture down into the active window pipeline
        dispatchGesture(gestureDescription, null, null) // Passing null uses the main system worker thread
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
        unregisterReceiver(screenStateReceiver)

        voiceEngineStarterJob?.cancel()
        voiceEngineStarterJob = null

        stopVoiceInteractionEngine()

        super.onDestroy()
    }

    public override fun onServiceConnected() {
        super.onServiceConnected()

        audioDucker = AudioDucker(this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // Android 13+
            registerReceiver(screenStateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenStateReceiver, filter)
        }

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


    private fun stopVoiceInteractionEngine() {
        if (isVoiceEngineStarted) {
            isVoiceEngineStarted = false
            VoiceCommandManager.stopEngine()
            audioDucker?.stopDucking()
            Log.d(TAG, "Stopped voice engine")
        }
    }

    private fun startVoiceInteractionEngine() {
        if (voiceEngineStarterJob?.isActive == true || isVoiceEngineStarted)  return

        val isVoiceCommandEnabled = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .getBoolean(getString(R.string.pref_key_pro_enable_voice), false)

        if (!isVoiceCommandEnabled) return

        voiceEngineStarterJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                val voiceModel = VoiceModelManager.getOrFetchModel(this@AdSkipperService)
                if (voiceModel != null) {
                    VoiceCommandManager.startEngine(voiceModel, audioDucker) { when(it) {
                        VoiceCommand.SWIPE_UP -> performSwipe(true)
                        VoiceCommand.SWIPE_DOWN -> performSwipe(false)
                    } }
                    isVoiceEngineStarted = true
                    Log.d(TAG, "started voice engine")
                }
            } catch (_ : SecurityException) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@AdSkipperService, R.string.error_init_voice, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }


    companion object {

        const val APP_ENABLE_DELAY_INTERVAL: Long = 2*60*1000L

        const val SUMMARY_NOTIF_INTERVAL = 7L // days

        const val SUMMARY_WORK_NAME = "stats_summary_work"

        private val TAG: String = AdSkipperService::class.java.getName()
    }
}
