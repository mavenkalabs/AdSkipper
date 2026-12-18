package com.mavenkalabs.adskipper

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.mavenkalabs.adskipper.engage.UsageDataManager
import com.mavenkalabs.adskipper.util.AppLog
import com.mavenkalabs.adskipper.util.FeedbackHelper
import com.mavenkalabs.adskipper.util.UiUtils
import com.mavenkalabs.adskipper.voice.VoiceTileService
import kotlin.time.Duration.Companion.days

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.settings_activity)
        setSupportActionBar(findViewById(R.id.settings_toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        private val requestAudioPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            val voiceCommandSwitch = findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_settings_voice_support))
            if (isGranted) {
                voiceCommandSwitch?.isChecked = true
                promptUserToAddTile(requireContext())
            } else {
                voiceCommandSwitch?.isChecked = false
                Toast.makeText(requireContext(), R.string.error_voice_permission, Toast.LENGTH_SHORT).show()
            }
        }

        fun promptUserToAddTile(context: Context) {
            // Only available on Android 13 (API 33) and above
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                // Fallback: Show instructions on how to add the tile manually
                Toast.makeText(requireContext(), R.string.label_voice_cmd_tile_desc, Toast.LENGTH_LONG).show()
                return
            }

            val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return

            statusBarManager.requestAddTileService(
                ComponentName(context, VoiceTileService::class.java),
                getString(R.string.label_voice_cmd_tile), // Label shown in the prompt
                Icon.createWithResource(context, R.drawable.ic_voice_cmd_tile), // Icon shown in the prompt
                context.mainExecutor
            ) {}
        }
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)

            // not available for old devices since the log capture needs permission request etc
            handleLogCapturePrefs()

            findPreference<Preference>(getString(R.string.pref_key_feedback))?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener { _ ->
                    FeedbackHelper.openFeedbackForm(
                        context = requireContext(),
                        appVersion = BuildConfig.VERSION_NAME
                    )

                    true
                }

            checkExperimentalPrefVisibility()

            // check for device specific features
            handleTVSupportPrefs()

            // handle voice prefs
            handleVoicePrefs()
        }

        private fun processExperimentalPrefChange(preference: Preference, newValue: Any) {
            val isChecked = newValue as Boolean
            UsageDataManager.init(requireContext())
            UsageDataManager.logExperimentalFeatureUsage(preference.key, isChecked)

            val prefs =  PreferenceManager.getDefaultSharedPreferences(requireContext())
            val lastEnabledOnKey = "${preference.key}${UsageDataManager.EXPERIMENTAL_FEATURE_ENABLED_ON_SUFFIX}".lowercase()
            val lastEnabledOn = prefs.getLong(lastEnabledOnKey, 0L)

            if (isChecked && lastEnabledOn == 0L) {
                prefs.edit {
                    putLong(lastEnabledOnKey, System.currentTimeMillis())
                }
            }
        }

        private fun checkExperimentalPrefVisibility() {
            val experimentalPrefCategory = findPreference<PreferenceCategory?>(getString(R.string.pref_key_cat_experimental))

            experimentalPrefCategory?.let { cat ->
                for (i in 0 until cat.preferenceCount) {
                    val pref = experimentalPrefCategory.getPreference(i)
                    val lastEnabledOnKey = "${pref.key}${UsageDataManager.EXPERIMENTAL_FEATURE_ENABLED_ON_SUFFIX}".lowercase()
                    val lastEnabledOn = pref.sharedPreferences?.getLong(lastEnabledOnKey, Long.MAX_VALUE)
                    lastEnabledOn?.let {
                        if (it <= (System.currentTimeMillis() - 7*UsageDataManager.EXPERIMENTAL_FEATURE_USAGE_LIFE_WEEKS.days.inWholeMilliseconds)) {
                            pref.isVisible = false
                        }
                    }
                }
            }
        }

        private fun handleTVSupportPrefs() {
            val tvSupportPref = findPreference<Preference?>(getString(R.string.pref_key_settings_tv_support))
            if (!UiUtils.isTV(requireContext())) {
                tvSupportPref?.isVisible = false
            } else {
                tvSupportPref?.onPreferenceChangeListener =
                    Preference.OnPreferenceChangeListener { pref, newValue ->
                        processExperimentalPrefChange(pref, newValue)

                        true
                    }
            }
        }

        private fun handleVoicePrefs() {
            val voiceCommandSwitch = findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_settings_voice_support))

            voiceCommandSwitch?.onPreferenceChangeListener =
                Preference.OnPreferenceChangeListener { pref, newValue ->
                    processExperimentalPrefChange(pref, newValue)

                    val isChecked = newValue as Boolean

                    if (!isChecked) {
                        return@OnPreferenceChangeListener true
                    }

                    val hasMicrophone = requireContext().packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

                    if (hasMicrophone) {
                        val isGranted = ContextCompat.checkSelfPermission(
                            requireContext(),
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED

                        if (isGranted) {
                            return@OnPreferenceChangeListener true
                        } else {
                            requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            return@OnPreferenceChangeListener false
                        }
                    } else {
                        Toast.makeText(requireContext(), R.string.error_init_voice, Toast.LENGTH_LONG).show()
                        return@OnPreferenceChangeListener false
                    }
                }
        }


        private fun handleLogCapturePrefs() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                var preference = findPreference<Preference?>(getString(R.string.pref_key_enable_logging))
                if (preference != null) {
                    preferenceScreen.removePreference(preference)
                }
                preference = findPreference(getString(R.string.pref_key_dump_logs))
                if (preference != null) {
                    preferenceScreen.removePreference(preference)
                }
            } else {
                val captureLogsPref =
                    findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_enable_logging))
                val saveLogsPref = findPreference<Preference>(getString(R.string.pref_key_dump_logs))

                saveLogsPref?.isVisible = (captureLogsPref?.isChecked == true)

                captureLogsPref?.onPreferenceChangeListener =
                    Preference.OnPreferenceChangeListener { _, newValue ->
                        val isChecked = newValue as Boolean
                        saveLogsPref?.isVisible = isChecked

                        if (isChecked) AppLog.enable() else AppLog.disable()

                        true
                    }

                saveLogsPref?.onPreferenceClickListener =
                    Preference.OnPreferenceClickListener { _ ->
                        AppLog.dump(context)
                        Toast.makeText(context, R.string.msg_dump_logs_success, Toast.LENGTH_SHORT)
                            .show()
                        true
                    }
            }
        }
    }
}