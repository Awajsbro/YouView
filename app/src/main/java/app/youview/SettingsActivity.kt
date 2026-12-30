package app.youview

import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Native youView settings. French UI. Changes apply immediately via [MainActivity].
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var prefs: YouViewPrefs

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

    private fun bindSwitch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        val view = findViewById<MaterialSwitch>(id)
        view.isChecked = initial
        view.setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    private fun notifyChanged() {
        MainActivity.instance?.onYouViewPrefsChanged()
    }
}
