package app.youview

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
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
    private lateinit var playerDragHandle: View
    private lateinit var miniChrome: View
    private lateinit var miniTitle: TextView
    private lateinit var bottomBar: BottomNavigationView
    private lateinit var queuePanel: View
    private lateinit var queueEmpty: TextView
    private lateinit var queueStore: QueueStore
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var updateChecker: UpdateChecker

    /**
     * Two GeckoSessions: [browseSession] keeps Accueil / Abonnements / Historique /
     * search results while [playerSession] loads the watch page. Pull-down docks
     * the player and reveals the untouched browse session — no history.back().
     */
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
    private var dragStartY = 0f
    private var dragArmed = false
    /** Last non-watch URL shown in the browse session (for SPA divert restore). */
    private var lastBrowseUrl: String = UrlPolicy.tabUrl(HomeTab.HOME)
    private var divertingWatchFromBrowse = false
    private var rootInsetsApplied = false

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
        setupWindowInsets()
        applyOrientation(resources.configuration)
        // After the first frame so a prior crash dialog does not race session setup.
        window.decorView.post { CrashReport.promptIfPresent(this) }
    }

    /**
     * Android 15+ draws edge-to-edge by default. Pad the root with system bar
     * insets outside immersive fullscreen so the YouTube header no longer sits
     * under the clock / status icons.
     */
    private fun setupWindowInsets() {
        val root = findViewById<View>(R.id.root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (fullscreen) {
                view.setPadding(0, 0, 0, 0)
            } else {
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            rootInsetsApplied = true
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }

    private var browseSessionNeedsHome = true

    private fun bindViews() {
        browseView = findViewById(R.id.browseView)
        playerView = findViewById(R.id.playerView)
        playerHost = findViewById(R.id.playerHost)
        playerActions = findViewById(R.id.playerActions)
        playerDragHandle = findViewById(R.id.playerDragHandle)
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
                // v16 bug: feed taps often arrive as isDirectNavigation=true or as
                // SPA LocationChange only. Always divert watch URLs out of browse.
                if (browsing && UrlPolicy.isWatchUrl(uri)) {
                    Log.i(TAG, "onLoadRequest watch divert direct=${request.isDirectNavigation} uri=$uri")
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
                if (session == browseSession) {
                    handleBrowseLocation(url)
                    return
                }
                if (session == playerSession && UrlPolicy.isWatchUrl(url)) {
                    val id = UrlPolicy.videoId(url)
                    currentVideoId = id
                    if (!id.isNullOrBlank()) {
                        queueStore.ensureNowPlaying(
                            QueueItem(id, currentTitle.ifBlank { id }, url ?: UrlPolicy.watchUrl(id)),
                        )
                        refreshQueue()
                    }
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
                // Only the watch session drives immersive chrome; browse/Shorts fullscreen
                // must not hide the native bottom bar.
                if (session != playerSession) return
                if (fullScreen) {
                    enterFullscreen()
                } else if (!isLandscape() && !isInPictureInPictureMode) {
                    exitFullscreen()
                }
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
        setupPlayerDragHandle()
    }

    private fun setupPlayerDragHandle() {
        playerDragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragArmed = playerOpen && !miniPlayer
                    dragStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragArmed && event.rawY - dragStartY > 72f * resources.displayMetrics.density) {
                        dragArmed = false
                        requestCollapsePlayer()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dragged = dragArmed && event.rawY - dragStartY > 72f * resources.displayMetrics.density
                    dragArmed = false
                    if (dragged) requestCollapsePlayer()
                    true
                }
                else -> false
            }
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

    private fun handleBrowseLocation(url: String?) {
        if (url.isNullOrBlank()) return
        if (divertingWatchFromBrowse) {
            if (!UrlPolicy.isWatchUrl(url) && UrlPolicy.isAllowed(url)) {
                lastBrowseUrl = url
                divertingWatchFromBrowse = false
                Log.i(TAG, "Browse restored after watch divert: $url")
            }
            return
        }
        if (UrlPolicy.isWatchUrl(url)) {
            // SPA navigations skip onLoadRequest; catch them here and keep browse
            // on the previous feed/search/history page for mini-player restore.
            Log.i(TAG, "onLocationChange watch divert uri=$url lastBrowse=$lastBrowseUrl")
            divertingWatchFromBrowse = true
            openPlayer(url)
            if (browseCanGoBack) {
                browseSession.goBack()
            } else {
                browseSession.loadUri(lastBrowseUrl)
            }
            return
        }
        if (UrlPolicy.isAllowed(url) && !url.startsWith("about:")) {
            lastBrowseUrl = url
        }
    }

    private fun handleHelperMessage(session: GeckoSession, message: Any) {
        val json = message as? JSONObject ?: return
        val type = json.optString("type")
        // Feed/search pages run in browseSession and may emit queue / collapse hooks.
        val fromBrowse = session != playerSession
        if (fromBrowse && type !in setOf("videoChanged", "addToQueue", "collapse", "openWatch")) return
        when (type) {
            "collapse" -> {
                Log.i(TAG, "helper collapse playerOpen=$playerOpen mini=$miniPlayer fs=$fullscreen")
                requestCollapsePlayer()
            }
            "openWatch" -> {
                val url = json.optString("url")
                if (UrlPolicy.isWatchUrl(url)) {
                    Log.i(TAG, "helper openWatch $url")
                    openPlayer(url)
                }
            }
            "addToQueue" -> {
                val id = json.optString("videoId")
                if (id.isBlank()) return
                // Never queue-add the video that is already now playing.
                if (id == currentVideoId || id == queueStore.nowPlaying()?.videoId) {
                    Toast.makeText(this, R.string.queue_already, Toast.LENGTH_SHORT).show()
                    return
                }
                val title = json.optString("title").ifBlank { id }
                val url = json.optString("url").ifBlank { UrlPolicy.watchUrl(id) }
                val added = queueStore.addAfterCurrent(QueueItem(id, title, url))
                Toast.makeText(
                    this,
                    if (added) R.string.queue_added else R.string.queue_already,
                    Toast.LENGTH_SHORT,
                ).show()
                refreshQueue()
            }
            "ended" -> playNextFromQueue()
            "videoChanged", "videoState" -> {
                if (fromBrowse) return
                val id = json.optString("videoId")
                if (id.isNotBlank()) {
                    currentVideoId = id
                    queueStore.ensureNowPlaying(
                        QueueItem(id, json.optString("title").ifBlank { currentTitle.ifBlank { id } }, UrlPolicy.watchUrl(id)),
                    )
                    refreshQueue()
                }
                val title = json.optString("title")
                if (title.isNotBlank()) {
                    currentTitle = title
                    miniTitle.text = title
                }
                playing = json.optBoolean("playing", playing)
            }
        }
    }

    private fun requestCollapsePlayer() {
        if (!playerOpen || miniPlayer) return
        if (fullscreen) exitFullscreen()
        collapsePlayer()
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
        val id = UrlPolicy.videoId(url)
        currentVideoId = id
        // Load a clean watch URL (drop radio/mix playlist params) so the player
        // session is not buried under YouTube Mix sheets that break pull-down.
        val playUrl = if (!id.isNullOrBlank()) UrlPolicy.watchUrl(id) else url
        if (!id.isNullOrBlank()) {
            queueStore.ensureNowPlaying(
                QueueItem(id, currentTitle.ifBlank { id }, playUrl),
            )
            refreshQueue()
        }
        Log.i(TAG, "openPlayer id=$id url=$playUrl (from=$url)")
        playerSession.loadUri(playUrl)
        playerSession.setActive(true)
        applyPlayerLayout()
        bindHelper(playerSession)
        // Enter immersive fullscreen immediately when already landscape.
        applyOrientation(resources.configuration)
    }

    private fun collapsePlayer() {
        if (!playerOpen) return
        miniPlayer = true
        fullscreen = false
        showSystemBars()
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
        showSystemBars()
        playerSession.loadUri("about:blank")
        applyPlayerLayout()
        stopService(Intent(this, PlaybackService::class.java))
    }

    private fun applyPlayerLayout() {
        val params = playerHost.layoutParams as ConstraintLayout.LayoutParams
        if (!playerOpen) {
            playerHost.visibility = View.GONE
            playerDragHandle.visibility = View.GONE
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            miniChrome.visibility = View.GONE
            playerActions.visibility = View.GONE
            return
        }
        playerHost.visibility = View.VISIBLE
        if (fullscreen) {
            // Immersive: hide custom chrome for both manual and landscape fullscreen.
            browseView.visibility = View.GONE
            bottomBar.visibility = View.GONE
            queuePanel.visibility = View.GONE
            playerActions.visibility = View.GONE
            miniChrome.visibility = View.GONE
            playerDragHandle.visibility = View.GONE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            playerHost.bringToFront()
        } else if (miniPlayer) {
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            playerActions.visibility = View.GONE
            miniChrome.visibility = View.VISIBLE
            playerDragHandle.visibility = View.GONE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = (72 * resources.displayMetrics.density).toInt()
            params.topToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToTop = R.id.bottomBar
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            miniTitle.text = currentTitle
        } else {
            browseView.visibility = View.GONE
            bottomBar.visibility = View.VISIBLE
            playerActions.visibility = View.VISIBLE
            miniChrome.visibility = View.GONE
            playerDragHandle.visibility = View.VISIBLE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = R.id.bottomBar
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
        }
        playerHost.layoutParams = params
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
            showSystemBars()
            applyPlayerLayout()
            applyOrientation(newConfig)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Orientation is delivered here (configChanges includes orientation|screenSize).
        // Reverse portrait reports ORIENTATION_PORTRAIT and correctly leaves fullscreen.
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

    private fun hideSystemBars() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun enterFullscreen() {
        if (!playerOpen) return
        Log.i(TAG, "enterFullscreen")
        fullscreen = true
        miniPlayer = false
        hideSystemBars()
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        // Prefer the privileged helper path (CSS fill + fullscreen button / requestFullscreen).
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "fullscreen"))
        sendHelper(playerSession, JSONObject().put("type", "enterFullscreen"))
    }

    private fun exitFullscreen() {
        val wasFullscreen = fullscreen
        Log.i(TAG, "exitFullscreen was=$wasFullscreen")
        fullscreen = false
        showSystemBars()
        try { playerSession.exitFullScreen() } catch (_: Exception) {}
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        if (wasFullscreen || playerOpen) {
            sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "expanded"))
            sendHelper(playerSession, JSONObject().put("type", "exitFullscreen"))
        }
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
        private const val TAG = "YouViewNav"
        var instance: MainActivity? = null
    }
}
