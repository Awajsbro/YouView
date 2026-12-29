package app.youview

import android.app.Application
import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

class YouViewApp : Application() {
    lateinit var runtime: GeckoRuntime
        private set

    @Volatile
    var helperExtension: WebExtension? = null
        private set

    private val helperReadyListeners = mutableListOf<(WebExtension) -> Unit>()

    fun whenHelperReady(listener: (WebExtension) -> Unit) {
        val current = helperExtension
        if (current != null) listener(current) else helperReadyListeners.add(listener)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        runtime = GeckoRuntime.create(
            this,
            GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .extensionsProcessEnabled(true)
                .consoleOutput(true)
                .build(),
        )
        runtime.settings.extensionsWebAPIEnabled = true
        installExtensions()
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

        data class BuiltIn(val path: String, val id: String)
        val builtins = listOf(
            BuiltIn("resource://android/assets/extensions/ublock/", "uBlock0@raymondhill.net"),
            BuiltIn("resource://android/assets/extensions/bgplay/", "video-bg-play@timdream.org"),
            BuiltIn("resource://android/assets/extensions/ycs/", "ycs-cont-public@pymaster.tw"),
            BuiltIn("resource://android/assets/extensions/youview-helper/", "helper@youview.local"),
        )
        builtins.forEach { item ->
            controller.ensureBuiltIn(item.path, item.id).accept(
                { extension ->
                    Log.i(TAG, "Extension ready: ${item.id}")
                    if (item.id == "helper@youview.local" && extension != null) {
                        helperExtension = extension
                        helperReadyListeners.toList().forEach { it(extension) }
                        helperReadyListeners.clear()
                    }
                },
                { error -> Log.e(TAG, "Extension failed: ${item.id}", error) },
            )
        }
    }

    companion object {
        private const val TAG = "YouViewApp"
        lateinit var instance: YouViewApp
            private set
    }
}
