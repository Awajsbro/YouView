package app.youview

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var browseView: GeckoView
    private lateinit var playerView: GeckoView
    private lateinit var playerHost: View
    private lateinit var playerActions: View
    private lateinit var miniChrome: View
    private lateinit var miniTitle: TextView
    private lateinit var bottomBar: BottomNavigationView
    private lateinit var queuePanel: View
    private lateinit var queueEmpty: TextView
    private lateinit var queueStore: QueueStore
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var updateChecker: UpdateChecker

    private lateinit var browseSession: GeckoSession
    private lateinit var playerSession: GeckoSession
    private var popupSession: GeckoSession? = null

    private var playerOpen = false
    private var miniPlayer = false
    private var fullscreen = false
    private var playing = false
    private var currentVideoId: String? = null
    private var currentTitle: String = ""
    private var browseCanGoBack = false
    private var playerCanGoBack = false
    private var geckoMedia: MediaSession? = null
    private var helperPort: WebExtension.Port? = null

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        setContentView(R.layout.activity_main)
        bindViews()
        queueStore = QueueStore(File(filesDir, "queue.json"))
        updateChecker = UpdateChecker(this)
        setupQueue()
        setupSessions()
        setupUi()
        handleIncoming(intent)
        if (savedInstanceState == null && browseSessionNeedsHome) {
            browseSession.loadUri(UrlPolicy.tabUrl(HomeTab.HOME))
        }
        requestNotificationPermission()
        updateChecker.check(false)
        applyOrientation(resources.configuration)
        // After the first frame so a prior crash dialog does not race session setup.
        window.decorView.post { CrashReport.promptIfPresent(this) }
    }

    private var browseSessionNeedsHome = true

    private fun bindViews() {
        browseView = findViewById(R.id.browseView)
        playerView = findViewById(R.id.playerView)
        playerHost = findViewById(R.id.playerHost)
        playerActions = findViewById(R.id.playerActions)
        miniChrome = findViewById(R.id.miniChrome)
        miniTitle = findViewById(R.id.miniTitle)
        bottomBar = findViewById(R.id.bottomBar)
        queuePanel = findViewById(R.id.queuePanel)
        queueEmpty = findViewById(R.id.queueEmpty)
    }

    private fun setupSessions() {
        val runtime = YouViewApp.instance.runtime
        browseSession = GeckoSession(sessionSettings())
        playerSession = GeckoSession(sessionSettings())
        attachDelegates(browseSession, browsing = true)
        attachDelegates(playerSession, browsing = false)
        browseSession.open(runtime)
        playerSession.open(runtime)
        browseView.setSession(browseSession)
        playerView.setSession(playerSession)
        bindHelper(browseSession)
        bindHelper(playerSession)
        browseSession.setActive(true)
        playerSession.setActive(true)
        YouViewApp.instance.whenHelperReady {
            runOnUiThread {
                bindHelper(browseSession)
                bindHelper(playerSession)
                connectHelperPort(it)
            }
        }
    }

    private fun connectHelperPort(extension: WebExtension) {
        extension.setMessageDelegate(
            object : WebExtension.MessageDelegate {
                override fun onConnect(port: WebExtension.Port) {
                    helperPort = port
                    port.setDelegate(object : WebExtension.PortDelegate {
                        override fun onPortMessage(message: Any, port: WebExtension.Port) {
                            runOnUiThread { handleHelperMessage(playerSession, message) }
                        }

                        override fun onDisconnect(port: WebExtension.Port) {
                            if (helperPort == port) helperPort = null
                        }
                    })
                }
            },
            "browser",
        )
    }

    private fun sessionSettings(): GeckoSessionSettings =
        GeckoSessionSettings.Builder()
            .usePrivateMode(false)
            .suspendMediaWhenInactive(false)
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .allowJavascript(true)
            .build()

    private fun bindHelper(session: GeckoSession) {
        val extension = YouViewApp.instance.helperExtension ?: return
        session.webExtensionController.setMessageDelegate(
            extension,
            object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender,
                ): GeckoResult<Any>? {
                    runOnUiThread { handleHelperMessage(session, message) }
                    return null
                }
            },
            "browser",
        )
    }

    private fun attachDelegates(session: GeckoSession, browsing: Boolean) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                if (!UrlPolicy.isAllowed(uri)) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, R.string.blocked_navigation, Toast.LENGTH_SHORT).show()
                    }
                    return GeckoResult.deny()
                }
                if (browsing && UrlPolicy.isWatchUrl(uri) && !request.isDirectNavigation) {
                    runOnUiThread { openPlayer(uri) }
                    return GeckoResult.deny()
                }
                return GeckoResult.allow()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (!UrlPolicy.isAllowed(uri)) return null
                val child = GeckoSession(sessionSettings())
                child.contentDelegate = object : GeckoSession.ContentDelegate {
                    override fun onCloseRequest(closed: GeckoSession) {
                        closed.close()
                        if (popupSession == closed) popupSession = null
                    }
                }
                popupSession = child
                // Keep Google sign-in popups in the same browsing session.
                browseSession.loadUri(uri)
                return GeckoResult.fromValue(child)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                if (session == browseSession) browseCanGoBack = canGoBack
                if (session == playerSession) playerCanGoBack = canGoBack
            }

            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (session == playerSession && UrlPolicy.isWatchUrl(url)) {
                    currentVideoId = UrlPolicy.videoId(url)
                    currentVideoId?.let { queueStore.setCurrentById(it) }
                }
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (session == playerSession && !title.isNullOrBlank()) {
                    currentTitle = title.removeSuffix(" - YouTube")
                    miniTitle.text = currentTitle
                }
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (fullScreen) enterFullscreen() else if (!isLandscape()) exitFullscreen()
            }
        }
        session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                if (session == playerSession) geckoMedia = mediaSession
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                geckoMedia = mediaSession
                playing = true
                startPlaybackService()
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                playing = false
                startPlaybackService()
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                playing = false
            }
        }
        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int>? {
                return GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
            }
        }
    }

    private fun setupUi() {
        bottomBar.setOnItemSelectedListener { item ->
            queuePanel.visibility = View.GONE
            when (item.itemId) {
                R.id.tab_home -> browseSession.loadUri(UrlPolicy.tabUrl(HomeTab.HOME))
                R.id.tab_shorts -> browseSession.loadUri(UrlPolicy.tabUrl(HomeTab.SHORTS))
                R.id.tab_subscriptions -> browseSession.loadUri(UrlPolicy.tabUrl(HomeTab.SUBSCRIPTIONS))
                R.id.tab_library -> browseSession.loadUri(UrlPolicy.tabUrl(HomeTab.LIBRARY))
                R.id.tab_queue -> {
                    queuePanel.visibility = View.VISIBLE
                    refreshQueue()
                    updateChecker.check(true)
                }
            }
            if (playerOpen && !miniPlayer && item.itemId != R.id.tab_queue) collapsePlayer()
            true
        }
        findViewById<View>(R.id.btnAddQueue).setOnClickListener { addCurrentToQueue() }
        findViewById<View>(R.id.btnOpenQueue).setOnClickListener {
            queuePanel.visibility = View.VISIBLE
            refreshQueue()
        }
        findViewById<View>(R.id.btnCommentSearch).setOnClickListener {
            sendHelper(playerSession, JSONObject().put("type", "focusCommentSearch"))
        }
        findViewById<ImageButton>(R.id.btnMiniClose).setOnClickListener { closePlayer() }
        miniChrome.setOnClickListener { expandPlayer() }
        findViewById<View>(R.id.btnClearQueue).setOnClickListener {
            queueStore.clear()
            refreshQueue()
        }
        playerHost.setOnClickListener {
            if (miniPlayer) expandPlayer()
        }
    }

    private fun setupQueue() {
        val list = findViewById<RecyclerView>(R.id.queueList)
        queueAdapter = QueueAdapter(
            onPlay = { index ->
                queueStore.playAt(index)?.let { openPlayer(it.url) }
                queuePanel.visibility = View.GONE
            },
            onRemove = { index ->
                queueStore.removeAt(index)
                refreshQueue()
            },
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = queueAdapter
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0,
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                queueStore.move(from, to)
                refreshQueue()
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
        }).attachToRecyclerView(list)
        refreshQueue()
    }

    private fun refreshQueue() {
        val items = queueStore.snapshot()
        queueAdapter.submit(items, queueStore.currentIndex)
        queueEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun handleHelperMessage(session: GeckoSession, message: Any) {
        val json = message as? JSONObject ?: return
        if (session != playerSession && json.optString("type") != "videoChanged") return
        when (json.optString("type")) {
            "collapse" -> if (playerOpen && !miniPlayer && !fullscreen) collapsePlayer()
            "ended" -> playNextFromQueue()
            "videoChanged", "videoState" -> {
                val id = json.optString("videoId")
                if (id.isNotBlank()) currentVideoId = id
                val title = json.optString("title")
                if (title.isNotBlank()) {
                    currentTitle = title
                    miniTitle.text = title
                }
                playing = json.optBoolean("playing", playing)
            }
        }
    }

    private fun sendHelper(session: GeckoSession, payload: JSONObject) {
        try {
            helperPort?.postMessage(payload)
        } catch (_: Exception) {
        }
    }

    fun openPlayer(url: String) {
        if (!UrlPolicy.isAllowed(url)) return
        playerOpen = true
        miniPlayer = false
        currentVideoId = UrlPolicy.videoId(url)
        playerSession.loadUri(url)
        playerSession.setActive(true)
        applyPlayerLayout()
        bindHelper(playerSession)
    }

    private fun collapsePlayer() {
        if (!playerOpen) return
        miniPlayer = true
        fullscreen = false
        applyPlayerLayout()
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "mini"))
    }

    private fun expandPlayer() {
        if (!playerOpen) return
        miniPlayer = false
        queuePanel.visibility = View.GONE
        applyPlayerLayout()
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "expanded"))
        applyOrientation(resources.configuration)
    }

    private fun closePlayer() {
        playerOpen = false
        miniPlayer = false
        playing = false
        fullscreen = false
        playerSession.loadUri("about:blank")
        applyPlayerLayout()
        stopService(Intent(this, PlaybackService::class.java))
    }

    private fun applyPlayerLayout() {
        val params = playerHost.layoutParams as ConstraintLayout.LayoutParams
        if (!playerOpen) {
            playerHost.visibility = View.GONE
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            return
        }
        playerHost.visibility = View.VISIBLE
        if (miniPlayer) {
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            playerActions.visibility = View.GONE
            miniChrome.visibility = View.VISIBLE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = (72 * resources.displayMetrics.density).toInt()
            params.bottomToTop = R.id.bottomBar
            params.topToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            miniTitle.text = currentTitle
        } else {
            browseView.visibility = if (fullscreen) View.GONE else View.GONE
            bottomBar.visibility = if (fullscreen) View.GONE else View.GONE
            playerActions.visibility = if (fullscreen) View.GONE else View.VISIBLE
            miniChrome.visibility = View.GONE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = if (fullscreen) ConstraintLayout.LayoutParams.UNSET else R.id.bottomBar
            params.bottomToBottom = if (fullscreen) ConstraintLayout.LayoutParams.PARENT_ID else ConstraintLayout.LayoutParams.UNSET
            browseView.visibility = View.GONE
        }
        playerHost.layoutParams = params
    }

    private fun addCurrentToQueue() {
        val id = currentVideoId ?: return
        val added = queueStore.add(QueueItem(id, currentTitle.ifBlank { id }, UrlPolicy.watchUrl(id)))
        Toast.makeText(this, if (added) R.string.queue_added else R.string.queue_already, Toast.LENGTH_SHORT).show()
        refreshQueue()
    }

    fun playNextFromQueue() {
        val next = queueStore.playNext() ?: return
        openPlayer(next.url)
        refreshQueue()
    }

    fun playFromNotification() {
        geckoMedia?.play()
        sendHelper(playerSession, JSONObject().put("type", "play"))
    }

    fun pauseFromNotification() {
        geckoMedia?.pause()
        sendHelper(playerSession, JSONObject().put("type", "pause"))
    }

    private fun startPlaybackService() {
        val intent = Intent(this, PlaybackService::class.java)
            .putExtra(PlaybackService.EXTRA_TITLE, currentTitle.ifBlank { getString(R.string.notification_playing) })
            .putExtra(PlaybackService.EXTRA_PLAYING, playing)
        ContextCompat.startForegroundService(this, intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerOpen && playing && !isInPictureInPictureMode) {
            enterPip()
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) return
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        enterPictureInPictureMode(params)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            miniPlayer = false
            fullscreen = true
            applyPlayerLayout()
            sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "pip"))
        } else if (playerOpen) {
            fullscreen = false
            applyPlayerLayout()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig)
    }

    private fun applyOrientation(config: Configuration) {
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (OrientationPolicy.shouldEnterFullscreen(landscape, playerOpen && !miniPlayer)) {
            enterFullscreen()
        } else if (OrientationPolicy.shouldExitFullscreen(landscape, fullscreen) && !isInPictureInPictureMode) {
            exitFullscreen()
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun enterFullscreen() {
        fullscreen = true
        miniPlayer = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        applyPlayerLayout()
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "fullscreen"))
    }

    private fun exitFullscreen() {
        fullscreen = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        try { playerSession.exitFullScreen() } catch (_: Exception) {}
        applyPlayerLayout()
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "expanded"))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (UrlPolicy.isWatchUrl(data)) {
            browseSessionNeedsHome = false
            openPlayer(data)
        } else if (UrlPolicy.isAllowed(data)) {
            browseSessionNeedsHome = false
            browseSession.loadUri(data)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            queuePanel.visibility == View.VISIBLE -> queuePanel.visibility = View.GONE
            fullscreen && !isInPictureInPictureMode -> exitFullscreen()
            playerOpen && !miniPlayer -> collapsePlayer()
            playerOpen && miniPlayer && playerCanGoBack -> playerSession.goBack()
            browseCanGoBack -> browseSession.goBack()
            playerOpen -> closePlayer()
            else -> super.onBackPressed()
        }
    }

    override fun onStart() {
        super.onStart()
        browseSession.setActive(true)
        playerSession.setActive(true)
        bindHelper(browseSession)
        bindHelper(playerSession)
    }

    override fun onStop() {
        super.onStop()
        // Keep sessions active so playback continues in background / lock screen.
        if (!(playerOpen && playing)) {
            browseSession.setActive(false)
        }
        playerSession.setActive(true)
        browseSession.setActive(true)
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        var instance: MainActivity? = null
    }
}
