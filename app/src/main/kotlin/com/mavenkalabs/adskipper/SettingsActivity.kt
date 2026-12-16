package com.mavenkalabs.adskipper

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.mavenkalabs.adskipper.engage.ExperimentalFeature
import com.mavenkalabs.adskipper.engage.UsageDataManager
import com.mavenkalabs.adskipper.util.AppLog
import com.mavenkalabs.adskipper.util.ProUtils
import com.mavenkalabs.adskipper.util.UiUtils
import com.mavenkalabs.adskipper.util.ProUtils
import com.mavenkalabs.adskipper.voice.VoiceTileService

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
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)

            // not available for old devices since the log capture needs permission request etc
            handleLogCapturePrefs()

            // check for device specific features
            handleTVSupportPrefs()
            handleProPrefs()
        }

        private fun handleTVSupportPrefs() {
            val tvSupportPref = findPreference<Preference?>(getString(R.string.pref_key_settings_tv_support))
            val experimentalCategory = findPreference<Preference?>(getString(R.string.pref_key_cat_experimental))
            if (!UiUtils.isTV(requireContext())) {
                tvSupportPref?.isVisible = false
                experimentalCategory?.isVisible = false
            } else {
                tvSupportPref?.onPreferenceChangeListener =
                    Preference.OnPreferenceChangeListener { _, newValue ->
                        val isChecked = newValue as Boolean
                        UsageDataManager.init(requireContext())
                        UsageDataManager.logExperimentalFeatureUsage(ExperimentalFeature.TV_SUPPORT, isChecked)

                        val prefs =  PreferenceManager.getDefaultSharedPreferences(requireContext())
                        val lastEnabledOnKey = getString(R.string.pref_key_experimental_tv_support_enabled_on)
                        val lastEnabledOn = prefs.getLong(lastEnabledOnKey, 0L)

                        if (isChecked && lastEnabledOn == 0L) {
                            prefs.edit {
                                putLong(lastEnabledOnKey, System.currentTimeMillis())
                                Log.d("ScreenshottingHandler", "Last enabled on inserted now")
                            }
                        }

                        true
                    }

            }
        }

        private fun handleProPrefs() {
            val proSettings = findPreference<PreferenceCategory>(getString(R.string.pref_key_pro_settings))
            if (proSettings != null) {
                if (ProUtils.isPro()) {
                    proSettings.isVisible = true

                    val voiceCommandSwitch = findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_pro_enable_voice))

                    voiceCommandSwitch?.onPreferenceChangeListener =
                        Preference.OnPreferenceChangeListener { _, newValue ->
                            val isChecked = newValue as Boolean

                            if (!isChecked) {
                                return@OnPreferenceChangeListener true
                            }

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
                        }
                } else {
                    preferenceScreen.removePreferenceRecursively(getString(R.string.pref_key_pro_settings))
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