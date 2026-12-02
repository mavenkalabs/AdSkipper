package com.mavenkalabs.adskipper

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.mavenkalabs.adskipper.util.AppLog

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
        }

        private fun handleTVSupportPrefs() {
            val pm = requireContext().packageManager
            val hasTvFeature = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
                    pm.hasSystemFeature("com.google.android.tv")

            val uiModeManager = requireContext().getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

            if (!hasTvFeature && !isTvMode) {
                val tvSupportPref = findPreference<Preference?>(getString(R.string.pref_key_settings_tv_support))
                tvSupportPref?.isVisible = false

                val experimentalCategory = findPreference<Preference?>(getString(R.string.pref_key_cat_experimental))
                experimentalCategory?.isVisible = false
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