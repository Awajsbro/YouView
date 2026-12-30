package app.youview

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Native youView settings. Changes apply immediately via [MainActivity].
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var prefs: YouViewPrefs
    private var languageReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = YouViewPrefs(this)

        findViewById<ImageButton>(R.id.btnSettingsBack).setOnClickListener { finish() }

        bindSwitch(R.id.switchTabHome, prefs.tabHomeVisible) {
            prefs.tabHomeVisible = it
            notifyChanged()
        }
        bindSwitch(R.id.switchTabShorts, prefs.tabShortsVisible) {
            prefs.tabShortsVisible = it
            notifyChanged()
        }
        bindSwitch(R.id.switchTabSubscriptions, prefs.tabSubscriptionsVisible) {
            prefs.tabSubscriptionsVisible = it
            notifyChanged()
        }
        bindSwitch(R.id.switchTabQueue, prefs.tabQueueVisible) {
            prefs.tabQueueVisible = it
            notifyChanged()
        }
        bindSwitch(R.id.switchAutoPip, prefs.autoPipOnHome) {
            prefs.autoPipOnHome = it
            notifyChanged()
        }
        bindSwitch(R.id.switchAutoFs, prefs.autoFullscreenLandscape) {
            prefs.autoFullscreenLandscape = it
            notifyChanged()
        }
        bindSwitch(R.id.switchHideShorts, prefs.hideShortsShelves) {
            prefs.hideShortsShelves = it
            notifyChanged()
        }
        bindSwitch(R.id.switchReversePortrait, prefs.reversePortrait) {
            prefs.reversePortrait = it
            notifyChanged()
        }

        bindLanguageSpinner()

        findViewById<TextView>(R.id.settingsVersion).text = getString(
            R.string.settings_version_fmt,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
        )
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCheckUpdate)
            .setOnClickListener {
                UpdateChecker(this).check(interactiveIfNone = true)
            }
    }

    private fun bindLanguageSpinner() {
        val spinner = findViewById<Spinner>(R.id.spinnerLanguage)
        val tags = LocaleHelper.SUPPORTED.map { it.first }
        val labels = tags.map { LocaleHelper.label(this, it) }
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )
        val current = prefs.uiLanguage
        val index = tags.indexOf(current).takeIf { it >= 0 } ?: 0
        spinner.setSelection(index, false)
        languageReady = true
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                if (!languageReady) return
                val tag = tags.getOrNull(position) ?: LocaleHelper.AUTO
                if (tag == prefs.uiLanguage) return
                prefs.uiLanguage = tag
                LocaleHelper.apply(tag)
                notifyChanged()
                // Recreate so string resources reload for the new locale.
                recreate()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun bindSwitch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        val view = findViewById<MaterialSwitch>(id)
        view.isChecked = initial
        view.setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun notifyChanged() {
        MainActivity.instance?.onYouViewPrefsChanged()
    }
}
