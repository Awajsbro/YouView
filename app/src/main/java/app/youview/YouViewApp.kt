package app.youview

import android.app.Application
import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.io.File

class YouViewApp : Application() {
    lateinit var runtime: GeckoRuntime
        private set

    @Volatile
    var helperExtension: WebExtension? = null
        private set

    private val helperReadyListeners = mutableListOf<(WebExtension) -> Unit>()

    fun whenHelperReady(listener: (WebExtension) -> Unit) {
        val current = helperExtension
        if (current != null) {
            listener(current)
        } else {
            synchronized(helperReadyListeners) {
                helperReadyListeners.add(listener)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Safe in every process: only installs an uncaught-exception hook.
        CrashReport.install(this)
        ThumbnailLoader.init(this)
        LocaleHelper.apply(YouViewPrefs(this).uiLanguage)
        instance = this

        // Child Gecko processes (:gpu, :tab, crash helper, …) also get this
        // Application instance. Creating GeckoRuntime there launches a second
        // GeckoThread before ServiceChildProcess can init the child, which
        // stalls at LIBS_READY and ends with the main process SIGKILL'd.
        if (!ProcessUtils.isMainProcess(this)) {
            Log.i(TAG, "Skipping GeckoRuntime init in non-main process")
            return
        }

        val geckoConfig = writeGeckoAutoplayConfig()
        runtime = GeckoRuntime.create(
            this,
            GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .extensionsProcessEnabled(true)
                .extensionsWebAPIEnabled(true)
                .consoleOutput(true)
                // Explicit path is read even for non-debuggable release APKs.
                .configFilePath(geckoConfig.absolutePath)
                .build(),
        )
        installExtensions()
    }

    /**
     * Allow audible autoplay after queue advance / cold watch loads. Written to
     * app-private storage and pointed at via [GeckoRuntimeSettings.Builder.configFilePath].
     */
    private fun writeGeckoAutoplayConfig(): File {
        val file = File(filesDir, "geckoview-config.yaml")
        // full-screen-api.allow-trusted-requests-only=false lets the helper enter
        // YouTube's real fullscreen without a tap (sensor landscape / queue advance).
        val yaml = """
            |prefs:
            |  media.autoplay.default: 0
            |  media.autoplay.blocking_policy: 0
            |  media.block-autoplay-until-in-foreground: false
            |  full-screen-api.allow-trusted-requests-only: false
            |""".trimMargin()
        try {
            file.writeText(yaml)
            Log.i(TAG, "Wrote Gecko autoplay config ${file.absolutePath}")
        } catch (error: Exception) {
            Log.e(TAG, "Could not write Gecko autoplay config", error)
        }
        return file
    }

    private fun installExtensions() {
        val controller = runtime.webExtensionController
        controller.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ) = org.mozilla.geckoview.GeckoResult.fromValue(
                WebExtension.PermissionPromptResponse(true, true, false),
            )
        }
        controller.setExtensionProcessDelegate(
            object : WebExtensionController.ExtensionProcessDelegate {
                override fun onDisabledProcessSpawning() {
                    Log.e(TAG, "Extension process spawning disabled after repeated crashes; retrying")
                    try {
                        controller.enableExtensionProcessSpawning()
                    } catch (error: Exception) {
                        Log.e(TAG, "Could not re-enable extension process spawning", error)
                    }
                }
            },
        )

        data class BuiltIn(val path: String, val id: String)
        val builtins = listOf(
            BuiltIn("resource://android/assets/extensions/ublock/", "uBlock0@raymondhill.net"),
            BuiltIn("resource://android/assets/extensions/bgplay/", "video-bg-play@timdream.org"),
            BuiltIn("resource://android/assets/extensions/ycs/", "ycs-cont-public@pymaster.tw"),
            BuiltIn("resource://android/assets/extensions/youview-helper/", "helper@youview.local"),
        )
        builtins.forEach { item ->
            try {
                controller.ensureBuiltIn(item.path, item.id).accept(
                    { extension ->
                        Log.i(TAG, "Extension ready: ${item.id}")
                        if (item.id == "helper@youview.local" && extension != null) {
                            onHelperReady(extension)
                        }
                    },
                    { error -> Log.e(TAG, "Extension failed: ${item.id}", error) },
                )
            } catch (error: Exception) {
                Log.e(TAG, "ensureBuiltIn threw for ${item.id}", error)
            }
        }
    }

    private fun onHelperReady(extension: WebExtension) {
        helperExtension = extension
        val listeners = synchronized(helperReadyListeners) {
            helperReadyListeners.toList().also { helperReadyListeners.clear() }
        }
        listeners.forEach { listener ->
            try {
                listener(extension)
            } catch (error: Exception) {
                Log.e(TAG, "helperReady listener failed", error)
            }
        }
    }

    companion object {
        private const val TAG = "YouViewApp"
        lateinit var instance: YouViewApp
            private set
    }
}
