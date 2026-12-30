package app.youview

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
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
    private lateinit var playerHost: FrameLayout
    private lateinit var playerDragHandle: View
    private lateinit var miniChrome: View
    private lateinit var miniTitle: TextView
    private lateinit var btnMiniPlay: ImageButton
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
    /** True only while GeckoSession reports DOM/content fullscreen. */
    private var geckoFullscreen = false
    /** True after this fullscreen session has been in landscape at least once. */
    private var fullscreenReachedLandscape = false
    /**
     * True when fullscreen was entered from portrait via YouTube's button, so we
     * hold until landscape is reached (avoids bouncing out during forced rotate).
     */
    private var holdPortraitFullscreen = false
    /** Ignore gecko fullscreen transitions briefly after a deliberate collapse. */
    private var suppressFullscreenUntilElapsed = 0L
    /** True after we captured a portrait watch-page video rect suitable for mini crop. */
    private var hasStableMiniCrop = false
    /**
     * Sensor landscape / PiP: fit the watch-page video with the same native
     * scale/clip as mini. DOM fullscreen needs a user gesture and fails here.
     * Manual YouTube FS (fromGecko) leaves this false so YT paints itself.
     */
    private var nativeVideoFit = false
    /** Bumped to cancel in-flight delayed video-fit posts after collapse/exit. */
    private var videoFitGeneration = 0
    /**
     * Portrait expanded GeckoView size captured before landscape/PiP. Used for
     * mini/native-fit so orientation cycles cannot poison the crop mapping.
     */
    private var fitBaseW = 0
    private var fitBaseH = 0
    private var playing = false
    private var currentVideoId: String? = null
    /** Video id we intentionally opened; used to detect YouTube autoplay preemption. */
    private var expectedVideoId: String? = null
    private var currentTitle: String = ""
    private var browseCanGoBack = false
    private var playerCanGoBack = false
    private var geckoMedia: MediaSession? = null
    private var helperPort: WebExtension.Port? = null
    private var dragStartY = 0f
    private var dragArmed = false
    /** Last non-watch URL shown in the browse session (for SPA divert restore). */
    private var lastBrowseUrl: String = UrlPolicy.tabUrl(HomeTab.HOME)
    private var lastBrowseScrollY: Int = 0
    private var divertingWatchFromBrowse = false
    /** Dedupes end→advance while openPlayer is loading the successor. */
    private var autoAdvancingUntilElapsed = 0L
    /** After a feed open, ignore browseScroll that would shrink the saved y. */
    private var freezeBrowseScroll = false
    /**
     * Window where we insist on play after queue advance / open. Cleared as soon
     * as the expected video is confirmed playing so a user pause sticks.
     */
    private var forcePlayUntilElapsed = 0L
    /** True while auto-start is still allowed to fight YouTube's cold-load pause. */
    private var forcePlayArmed = false
    private var userPausedPlayback = false
    private var playAttemptGeneration = 0
    /**
     * Same-document nav / play strategy. Default [STRATEGY_CHAIN]. Test builds
     * may override via DEBUG_STRATEGY; release always stays on chain.
     */
    private var navStrategy: String = STRATEGY_CHAIN
    /** Last play-button rect from the helper (CSS px in GeckoView content space). */
    private var lastPlayButtonRect: JSONObject? = null
    /**
     * Set when the helper reports ended/nearEnd/upNext for the video we are
     * playing. ytPreempt is only allowed while this matches [currentVideoId].
     */
    private var endReachedForVideoId: String? = null
    private var debugHookReceiver: android.content.BroadcastReceiver? = null
    private var rootInsetsApplied = false
    private var expandedPlayerW = 0
    private var expandedPlayerH = 0
    private var videoCssLeft = 0f
    private var videoCssTop = 0f
    private var videoCssW = 0f
    private var videoCssH = 0f
    private var videoInnerW = 0f
    private var videoInnerH = 0f
    private var videoPixelW = 0
    private var videoPixelH = 0
    private var lastVideoDiag = ""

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
        registerDebugHooksIfEnabled()
        // After the first frame so a prior crash dialog does not race session setup.
        window.decorView.post { CrashReport.promptIfPresent(this) }
    }

    /**
     * Test APKs only ([BuildConfig.ENABLE_TEST_HOOKS]):
     *
     * ```
     * adb shell am broadcast -a app.youview.DEBUG_SEEK_NEAR_END -p app.youview
     * adb shell am broadcast -a app.youview.DEBUG_STRATEGY -p app.youview --es name chain
     * adb shell am broadcast -a app.youview.DEBUG_QUEUE -p app.youview --es ids "id1,id2,id3"
     * adb shell am broadcast -a app.youview.DEBUG_PROBE -p app.youview
     * ```
     */
    private fun registerDebugHooksIfEnabled() {
        if (!BuildConfig.ENABLE_TEST_HOOKS) return
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                when (intent?.action) {
                    ACTION_DEBUG_SEEK_NEAR_END -> {
                        val before = intent.getIntExtra("seconds", 5).coerceIn(1, 30)
                        Log.i(TAG, "debugSeekNearEnd before=${before}s playerOpen=$playerOpen")
                        if (!playerOpen) return
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "debugSeekNearEnd")
                                .put("secondsBeforeEnd", before),
                        )
                    }
                    ACTION_DEBUG_STRATEGY -> {
                        val name = intent.getStringExtra("name")
                            ?.trim()
                            ?.lowercase()
                            .orEmpty()
                            .ifBlank { STRATEGY_CHAIN }
                        navStrategy = name
                        Log.i(TAG, "debugStrategy name=$navStrategy")
                        sendHelper(
                            playerSession,
                            JSONObject().put("type", "setNavStrategy").put("name", navStrategy),
                        )
                        sendHelper(
                            browseSession,
                            JSONObject().put("type", "setNavStrategy").put("name", navStrategy),
                        )
                    }
                    ACTION_DEBUG_QUEUE -> {
                        val raw = intent.getStringExtra("ids").orEmpty()
                        val ids = raw.split(',', ' ', ';', '\n')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        Log.i(TAG, "debugQueue ids=${ids.joinToString(",")}")
                        if (ids.isEmpty()) return
                        queueStore.clear()
                        ids.forEachIndexed { index, id ->
                            val item = QueueItem(
                                videoId = id,
                                title = id,
                                url = UrlPolicy.watchUrl(id),
                                queued = index > 0,
                            )
                            if (index == 0) queueStore.ensureNowPlaying(item)
                            else queueStore.addAfterCurrent(item.copy(queued = true))
                        }
                        refreshQueue()
                    }
                    ACTION_DEBUG_PROBE -> {
                        Log.i(TAG, "debugProbe requested strategy=$navStrategy")
                        sendHelper(playerSession, JSONObject().put("type", "debugProbe"))
                    }
                }
            }
        }
        debugHookReceiver = receiver
        val filter = android.content.IntentFilter().apply {
            addAction(ACTION_DEBUG_SEEK_NEAR_END)
            addAction(ACTION_DEBUG_STRATEGY)
            addAction(ACTION_DEBUG_QUEUE)
            addAction(ACTION_DEBUG_PROBE)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, android.content.Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        Log.i(
            TAG,
            "test hooks enabled: $ACTION_DEBUG_SEEK_NEAR_END $ACTION_DEBUG_STRATEGY " +
                "$ACTION_DEBUG_QUEUE $ACTION_DEBUG_PROBE defaultStrategy=$navStrategy",
        )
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
        // TextureView can be scaled/clipped; SurfaceView ignores view transforms and
        // often goes black when the GeckoView is resized.
        browseView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        playerView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        playerHost = findViewById(R.id.playerHost)
        playerDragHandle = findViewById(R.id.playerDragHandle)
        miniChrome = findViewById(R.id.miniChrome)
        miniTitle = findViewById(R.id.miniTitle)
        btnMiniPlay = findViewById(R.id.btnMiniPlay)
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
                    val id = UrlPolicy.videoId(uri)
                    val now = android.os.SystemClock.elapsedRealtime()
                    // navigateWatch is broadcast to every tab; browse must NOT
                    // re-open the player (that was wiping preserveChrome / mini / FS).
                    if (
                        playerOpen &&
                        (
                            id != null && (id == expectedVideoId || id == currentVideoId) ||
                                now < autoAdvancingUntilElapsed
                            )
                    ) {
                        Log.i(
                            TAG,
                            "onLoadRequest watch divert ignored (player owns) " +
                                "direct=${request.isDirectNavigation} uri=$uri " +
                                "expected=$expectedVideoId current=$currentVideoId",
                        )
                        return GeckoResult.deny()
                    }
                    Log.i(TAG, "onLoadRequest watch divert direct=${request.isDirectNavigation} uri=$uri")
                    runOnUiThread {
                        // Feed stays put — preserve scroll/items; only the player loads watch.
                        freezeBrowseScroll = true
                        openPlayer(uri)
                    }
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
                    if (!id.isNullOrBlank()) {
                        handlePlayerVideoId(
                            id,
                            url ?: UrlPolicy.watchUrl(id),
                            source = "locationChange",
                        )
                    }
                }
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (session != playerSession) return
                applyKnownTitle(sanitizeTitle(title))
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (session != playerSession) return
                geckoFullscreen = fullScreen
                Log.i(
                    TAG,
                    "gecko onFullScreen=$fullScreen landscape=${isLandscape()} mini=$miniPlayer " +
                        "fs=$fullscreen suppress=${android.os.SystemClock.elapsedRealtime() < suppressFullscreenUntilElapsed} " +
                        "diag=$lastVideoDiag",
                )
                if (fullScreen) {
                    // A swipe-to-mini must never promote into fullscreen. YouTube
                    // sometimes emits onFullScreen right after the dock resize.
                    if (miniPlayer ||
                        android.os.SystemClock.elapsedRealtime() < suppressFullscreenUntilElapsed
                    ) {
                        Log.i(TAG, "ignore gecko fullscreen while mini/suppressed")
                        // Defer exitFullScreen — clearing immediately blacks the
                        // TextureView before the mini crop can paint a frame.
                        playerHost.postDelayed({
                            if (miniPlayer && geckoFullscreen) clearGeckoFullscreen()
                        }, 750L)
                        scheduleMiniTransform()
                        return
                    }
                    enterFullscreen(requestYoutube = false, fromGecko = true)
                } else if (fullscreen && !isInPictureInPictureMode) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    // Queue advance reloads the watch page and YT drops DOM FS;
                    // keep our immersive chrome (esp. sensor landscape native fit).
                    if (now < autoAdvancingUntilElapsed || (nativeVideoFit && isLandscape())) {
                        Log.i(
                            TAG,
                            "ignore gecko fullscreen exit during advance/nativeFit " +
                                "advance=${now < autoAdvancingUntilElapsed} nativeFit=$nativeVideoFit",
                        )
                        return
                    }
                    // Always leave app fullscreen when YouTube exits, even if still
                    // landscape — otherwise orientation stays locked.
                    exitFullscreen()
                }
            }
        }
        session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                if (session == playerSession) {
                    geckoMedia = mediaSession
                    // Prefer helper play after canplay; media session play is a backup.
                    if (!playing) {
                        try {
                            mediaSession.play()
                        } catch (_: Exception) {
                        }
                        maybeForcePlay("mediaActivated")
                    }
                }
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                geckoMedia = mediaSession
                playing = true
                userPausedPlayback = false
                disarmForcePlay("mediaPlay")
                updateMiniPlayButton()
                startPlaybackService()
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                val now = android.os.SystemClock.elapsedRealtime()
                Log.i(
                    TAG,
                    "mediaSession pause mini=$miniPlayer pip=${isInPictureInPictureMode} " +
                        "forcePlayArmed=$forcePlayArmed " +
                        "forcePlay=${now < forcePlayUntilElapsed} diag=$lastVideoDiag",
                )
                // Home→PiP often pauses the media session; keep playback going.
                // Only fight cold-load pauses while forcePlay is still armed —
                // once the new video is confirmed playing we disarm so a user
                // pause sticks.
                if (isInPictureInPictureMode || forcePlayArmed) {
                    playing = true
                    try {
                        mediaSession.play()
                    } catch (_: Exception) {
                    }
                    sendHelper(
                        playerSession,
                        JSONObject()
                            .put("type", "play")
                            .put("expectedVideoId", expectedVideoId ?: "")
                            .put("reason", "mediaPauseResume")
                            .put("strategy", navStrategy),
                    )
                    startPlaybackService()
                    return
                }
                userPausedPlayback = true
                playing = false
                updateMiniPlayButton()
                startPlaybackService()
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                if (forcePlayArmed) {
                    maybeForcePlay("mediaStop")
                    return
                }
                playing = false
            }
        }
        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int>? {
                // Autoplays after queue advance need an explicit allow; Gecko
                // prompts separately for audible vs inaudible media.
                Log.i(TAG, "contentPermission type=${perm.permission} uri=${perm.uri}")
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
                R.id.tab_queue -> showQueuePanel()
            }
            if (playerOpen && !miniPlayer && item.itemId != R.id.tab_queue) collapsePlayer()
            true
        }
        findViewById<ImageButton>(R.id.btnMiniClose).setOnClickListener { closePlayer() }
        btnMiniPlay.setOnClickListener {
            if (playing) pauseFromNotification() else playFromNotification()
        }
        // Manual update check only — not when merely opening the queue tab.
        findViewById<View>(R.id.queueTitleHeader).setOnLongClickListener {
            updateChecker.check(true)
            true
        }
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
            // SPA navigations skip onLoadRequest. Prefer not mutating browse when
            // JS already intercepted the tap (openWatch); otherwise unwind history.
            Log.i(TAG, "onLocationChange watch divert uri=$url lastBrowse=$lastBrowseUrl scrollY=$lastBrowseScrollY")
            freezeBrowseScroll = true
            divertingWatchFromBrowse = true
            openPlayer(url)
            if (browseCanGoBack) {
                browseSession.goBack()
            } else if (lastBrowseUrl.isNotBlank() && !UrlPolicy.isWatchUrl(lastBrowseUrl)) {
                browseSession.loadUri(lastBrowseUrl)
            }
            return
        }
        if (UrlPolicy.isAllowed(url) && !url.startsWith("about:")) {
            lastBrowseUrl = url
            // Do not request scroll restore here — that races goBack and overwrites y.
        }
    }

    private fun handleHelperMessage(session: GeckoSession, message: Any) {
        val json = message as? JSONObject ?: return
        val type = json.optString("type")
        // Feed/search pages run in browseSession and may emit queue / collapse hooks.
        val fromBrowse = session != playerSession
        if (
            fromBrowse &&
            type !in setOf(
                "videoChanged",
                "addToQueue",
                "collapse",
                "openWatch",
                "browseScroll",
                "browseScrollRestore",
            )
        ) {
            return
        }
        when (type) {
            "collapse" -> {
                Log.i(TAG, "helper collapse playerOpen=$playerOpen mini=$miniPlayer fs=$fullscreen")
                requestCollapsePlayer()
            }
            "openWatch" -> {
                val url = json.optString("url")
                if (UrlPolicy.isWatchUrl(url)) {
                    // Browse page was left untouched (click intercepted) — freeze scroll.
                    freezeBrowseScroll = true
                    val y = json.optInt("scrollY", lastBrowseScrollY)
                    if (y > lastBrowseScrollY) lastBrowseScrollY = y
                    Log.i(TAG, "helper openWatch $url scrollY=$lastBrowseScrollY")
                    openPlayer(url)
                }
            }
            "browseScroll" -> {
                val y = json.optInt("y", -1)
                val reason = json.optString("reason")
                if (y > lastBrowseScrollY) {
                    lastBrowseScrollY = y
                    if (reason == "scroll" || reason == "watchClick" || reason == "openWatch") {
                        freezeBrowseScroll = false
                    }
                } else if (y > 0 && !freezeBrowseScroll) {
                    lastBrowseScrollY = y
                } else if (freezeBrowseScroll && y < lastBrowseScrollY) {
                    Log.i(
                        TAG,
                        "browseScroll ignored (frozen) y=$y kept=$lastBrowseScrollY reason=$reason",
                    )
                    return
                }
                Log.i(TAG, "browseScroll y=$y kept=$lastBrowseScrollY reason=$reason url=${json.optString("url")}")
            }
            "browseScrollRestore" -> {
                Log.i(
                    TAG,
                    "scrollRestore ack y=${json.optInt("y")} reason=${json.optString("reason")} " +
                        "url=${json.optString("url")}",
                )
            }
            "addToQueue" -> {
                val id = json.optString("videoId")
                if (id.isBlank()) return
                // Never queue-add the video that is already now playing.
                if (id == currentVideoId || id == queueStore.nowPlaying()?.videoId) {
                    Toast.makeText(this, R.string.queue_already, Toast.LENGTH_SHORT).show()
                    return
                }
                val title = sanitizeTitle(json.optString("title")).ifBlank { id }
                val url = json.optString("url").ifBlank { UrlPolicy.watchUrl(id) }
                val added = queueStore.addAfterCurrent(QueueItem(id, title, url))
                Toast.makeText(
                    this,
                    if (added) R.string.queue_added else R.string.queue_already,
                    Toast.LENGTH_SHORT,
                ).show()
                refreshQueue()
            }
            "ended" -> {
                if (fromBrowse) return
                val id = json.optString("videoId").ifBlank { currentVideoId.orEmpty() }
                val reason = json.optString("reason", "ended")
                if (id.isNotBlank()) endReachedForVideoId = id
                Log.i(
                    TAG,
                    "endDetect reason=$reason id=$id current=$currentVideoId " +
                        "mini=$miniPlayer fs=$fullscreen pip=${isInPictureInPictureMode} " +
                        "queue=${queueStore.snapshot().size}",
                )
                playNextFromQueue(reason)
            }
            "playAttempt" -> {
                if (fromBrowse) return
                val id = json.optString("videoId")
                val paused = json.optBoolean("paused", true)
                val rejected = json.optString("error")
                val currentTime = json.optDouble("currentTime", 0.0)
                Log.i(
                    TAG,
                    "playAttempt id=$id expected=$expectedVideoId paused=$paused " +
                        "t=$currentTime error=${rejected.ifBlank { "-" }} " +
                        "method=${json.optString("method")} strategy=$navStrategy",
                )
                if (id.isNotBlank() && expectedVideoId != null && id != expectedVideoId) return
                if (!paused && rejected.isBlank() && (expectedVideoId == null || id == expectedVideoId)) {
                    playing = true
                    disarmForcePlay("playAttempt")
                    updateMiniPlayButton()
                } else if (!userPausedPlayback && forcePlayArmed) {
                    playing = false
                    updateMiniPlayButton()
                }
            }
            "strategyLog" -> {
                Log.i(
                    TAG,
                    "strategy step=${json.optString("step")} detail=${json.optString("detail")} " +
                        "strategy=${json.optString("strategy")} id=${json.optString("videoId")}",
                )
            }
            "navOutcome" -> {
                if (fromBrowse) return
                val ok = json.optBoolean("ok", false)
                val method = json.optString("method")
                val skipNav = json.optBoolean("skipNav", false)
                rememberPlayButtonRect(json.optJSONObject("playButtonRect"))
                Log.i(
                    TAG,
                    "navOutcome ok=$ok method=$method skipNav=$skipNav " +
                        "error=${json.optString("error")} strategy=${json.optString("strategy")} " +
                        "current=${json.optString("currentId")} next=${json.optString("videoId")}",
                )
                if (!ok && !skipNav) {
                    // Same-document strategies failed — fall back to a cold loadUri.
                    val id = json.optString("videoId").ifBlank { expectedVideoId.orEmpty() }
                    if (id.isNotBlank()) {
                        Log.i(TAG, "navOutcome fallback loadUri id=$id")
                        playerSession.setActive(true)
                        playerSession.loadUri(UrlPolicy.watchUrl(id))
                    }
                }
                if (ok || skipNav) {
                    scheduleTrustedTapFallbacks("navOutcome")
                }
            }
            "playButtonRect" -> {
                if (fromBrowse) return
                rememberPlayButtonRect(json.optJSONObject("rect"))
                Log.i(TAG, "playButtonRect ${lastPlayButtonRect ?: JSONObject()}")
            }
            "debugProbe" -> {
                Log.i(TAG, "debugProbe ${json}")
            }
            "pauseDiag" -> {
                if (fromBrowse) return
                rememberVideoDiag(json)
                Log.i(TAG, "pauseDiag mini=$miniPlayer fs=$fullscreen geckoFs=$geckoFullscreen $lastVideoDiag")
            }
            "videoChanged", "videoState" -> {
                if (fromBrowse) return
                val id = json.optString("videoId")
                val title = sanitizeTitle(json.optString("title"))
                if (id.isNotBlank()) {
                    handlePlayerVideoId(id, UrlPolicy.watchUrl(id), source = type, title = title)
                    // Never apply a foreign/stale title onto the new now-playing row.
                    if (id == currentVideoId || id == expectedVideoId) {
                        applyKnownTitle(title)
                    }
                }
                // Trust the page's paused bit over a stale native playing flag.
                if (json.has("playing") && (id.isBlank() || id == currentVideoId || id == expectedVideoId)) {
                    playing = json.optBoolean("playing")
                    if (playing) disarmForcePlay("videoState")
                }
                updateMiniPlayButton()
                rememberVideoDiag(json)
                if (json.optBoolean("ended", false) && type == "videoState") {
                    if (id.isNotBlank() && (id == currentVideoId || id == expectedVideoId)) {
                        endReachedForVideoId = id
                        Log.i(TAG, "endDetect reason=videoStateEnded id=$id")
                        playNextFromQueue("videoStateEnded")
                    }
                } else if (
                    !userPausedPlayback &&
                    forcePlayArmed &&
                    !playing &&
                    id.isNotBlank() &&
                    id == expectedVideoId
                ) {
                    maybeForcePlay("state:$type")
                }
                Log.i(TAG, "playerState playing=$playing mini=$miniPlayer id=$currentVideoId $lastVideoDiag")
                if (miniPlayer) scheduleMiniTransform()
                else if (nativeVideoFit && fullscreen) scheduleVideoFitTransform()
            }
        }
    }

    private fun rememberPlayButtonRect(rect: JSONObject?) {
        if (rect == null) return
        lastPlayButtonRect = rect
    }

    private fun prefersSameDocumentNav(): Boolean =
        when (navStrategy) {
            STRATEGY_LOADURI, STRATEGY_PLAYBTN, STRATEGY_TRUSTEDTAP -> false
            else -> true
        }

    private fun handlePlayerVideoId(
        id: String,
        url: String,
        source: String,
        title: String = currentTitle,
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < autoAdvancingUntilElapsed && expectedVideoId != null && id != expectedVideoId) {
            Log.i(TAG, "autoAdvance ignore foreign id=$id expected=$expectedVideoId source=$source")
            // Do not loadUri here — that stacked a second navigation on navigateWatch.
            return
        }
        val nextQueued = queueStore.snapshot().getOrNull(1)?.videoId
        val reachedEnd = endReachedForVideoId != null && endReachedForVideoId == currentVideoId
        if (
            QueueAdvancePolicy.shouldForceQueueAdvance(
                incomingVideoId = id,
                currentVideoId = currentVideoId,
                expectedVideoId = expectedVideoId,
                nextQueuedVideoId = nextQueued,
                currentReachedEnd = reachedEnd,
            )
        ) {
            Log.i(
                TAG,
                "endDetect reason=ytPreempt source=$source incoming=$id " +
                    "current=$currentVideoId expected=$expectedVideoId next=$nextQueued " +
                    "endArmed=$endReachedForVideoId",
            )
            playNextFromQueue("ytPreempt:$source")
            return
        }
        currentVideoId = id
        queueStore.ensureNowPlaying(
            QueueItem(id, title.ifBlank { currentTitle.ifBlank { id } }, url),
        )
        refreshQueue()
    }

    private fun requestBrowseScrollRestore(reason: String) {
        val y = lastBrowseScrollY
        Log.i(TAG, "scrollRestore request reason=$reason y=$y url=$lastBrowseUrl")
        val payload = JSONObject()
            .put("type", "restoreBrowseScroll")
            .put("y", y)
            .put("reason", reason)
            .put("url", lastBrowseUrl)
        // Port may be owned by either session; browse helper also self-restores
        // from sessionStorage on pageshow/resize.
        sendHelper(browseSession, payload)
        sendHelper(playerSession, payload)
        listOf(50L, 200L, 500L, 900L).forEach { delay ->
            browseView.postDelayed({
                sendHelper(browseSession, payload)
            }, delay)
        }
    }

    private fun showQueuePanel() {
        queuePanel.visibility = View.VISIBLE
        // playerHost.bringToFront() during fullscreen leaves the panel behind.
        queuePanel.bringToFront()
        // Keep the mini dock above the queue sheet so collapse stays usable.
        if (playerOpen && miniPlayer) playerHost.bringToFront()
        bottomBar.bringToFront()
        refreshQueue()
    }

    private fun rememberVideoDiag(json: JSONObject) {
        val diag = json.optJSONObject("diag") ?: return
        val rect = diag.optJSONObject("rect")
        val innerW = diag.optDouble("innerWidth", videoInnerW.toDouble()).toFloat()
        val innerH = diag.optDouble("innerHeight", videoInnerH.toDouble()).toFloat()
        videoPixelW = diag.optInt("videoWidth", videoPixelW)
        videoPixelH = diag.optInt("videoHeight", videoPixelH)
        lastVideoDiag = diag.toString()
        if (rect == null || diag.optBoolean("fullscreen", false)) return
        val left = rect.optDouble("left", 0.0).toFloat()
        val top = rect.optDouble("top", 0.0).toFloat()
        val w = rect.optDouble("width", 0.0).toFloat()
        val h = rect.optDouble("height", 0.0).toFloat()
        // While native-fitting landscape/PiP, always track live rect changes so a
        // stale portrait crop cannot leave page chrome covering the video.
        val accept = if (nativeVideoFit && fullscreen) {
            isUsableFitRect(left, top, w, h, innerW, innerH)
        } else {
            isStableMiniCropRect(left, top, w, h, innerW, innerH)
        }
        if (!accept) {
            if (!hasStableMiniCrop) {
                if (innerW > 1f) videoInnerW = innerW
                if (innerH > 1f && innerH >= innerW) videoInnerH = innerH
            }
            return
        }
        val changed =
            left != videoCssLeft || top != videoCssTop || w != videoCssW || h != videoCssH ||
                innerW != videoInnerW || innerH != videoInnerH
        videoCssLeft = left
        videoCssTop = top
        videoCssW = w
        videoCssH = h
        videoInnerW = innerW
        videoInnerH = innerH
        hasStableMiniCrop = true
        if (changed && nativeVideoFit && fullscreen) scheduleVideoFitTransform()
    }

    private fun isStableMiniCropRect(
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        innerW: Float,
        innerH: Float,
    ): Boolean {
        if (w < 8f || h < 8f || innerW < 8f || innerH < 8f) return false
        // Reject scrolled content (player far down) and landscape pillarbox leftovers.
        if (top > innerH * 0.2f) return false
        // top≈0 usually means the measured box still includes the YT header.
        if (top < 24f) return false
        if (left > innerW * 0.15f) return false
        if (w < innerW * 0.7f) return false
        // Horizontal 16:9-ish player in a portrait page.
        val aspect = w / h
        return aspect in 1.2f..2.2f
    }

    private fun isUsableFitRect(
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        innerW: Float,
        innerH: Float,
    ): Boolean {
        if (w < 8f || h < 8f || innerW < 8f || innerH < 8f) return false
        if (top > innerH * 0.55f) return false
        if (w < innerW * 0.35f) return false
        val aspect = w / h
        return aspect in 1.1f..2.5f
    }

    private fun horizontalVideo(): Boolean {
        if (videoPixelW > 0 && videoPixelH > 0) return videoPixelW >= videoPixelH
        return true
    }

    private fun applyKnownTitle(title: String) {
        if (title.isBlank()) return
        currentTitle = title
        miniTitle.text = title
        val id = currentVideoId
        if (!id.isNullOrBlank() && queueStore.updateTitle(id, title)) {
            refreshQueue()
        }
    }

    private fun updateMiniPlayButton() {
        if (!::btnMiniPlay.isInitialized) return
        btnMiniPlay.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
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

    fun openPlayer(url: String, preserveChrome: Boolean = false) {
        if (!UrlPolicy.isAllowed(url)) return
        val keepMini = preserveChrome && miniPlayer
        val keepFs = preserveChrome && fullscreen && !miniPlayer
        val keepPip = preserveChrome && isInPictureInPictureMode
        playerOpen = true
        if (!preserveChrome) {
            miniPlayer = false
            suppressFullscreenUntilElapsed = 0L
            // Manual / diverted open — not an end-driven advance.
            endReachedForVideoId = null
        }
        val id = UrlPolicy.videoId(url)
        // Capture previous id BEFORE we overwrite currentVideoId.
        val previousId = currentVideoId
        // Keep a known title across queue advance; only clear on a cold open.
        val titleForQueue = when {
            preserveChrome && currentTitle.isNotBlank() -> currentTitle
            else -> ""
        }
        // Drop previous title so a new watch never inherits another video's name
        // or a stale "YouTube" placeholder.
        if (id != null && id != previousId) {
            if (!preserveChrome) currentTitle = ""
            hasStableMiniCrop = false
            videoCssLeft = 0f
            videoCssTop = 0f
            videoCssW = 0f
            videoCssH = 0f
            fitBaseW = 0
            fitBaseH = 0
        }
        expectedVideoId = id
        currentVideoId = id
        userPausedPlayback = false
        playing = false
        updateMiniPlayButton()
        // Load a clean watch URL (drop radio/mix playlist params) so the player
        // session is not buried under YouTube Mix sheets that break pull-down.
        val playUrl = if (!id.isNullOrBlank()) UrlPolicy.watchUrl(id) else url
        if (!id.isNullOrBlank()) {
            // Use video id until a real title arrives — never store "YouTube".
            queueStore.ensureNowPlaying(
                QueueItem(id, titleForQueue.ifBlank { id }, playUrl),
            )
            refreshQueue()
        }
        val sameDoc = preserveChrome &&
            prefersSameDocumentNav() &&
            !id.isNullOrBlank() &&
            previousId != null &&
            previousId != id
        Log.i(
            TAG,
            "openPlayer id=$id expected=$expectedVideoId url=$playUrl " +
                "(from=$url preserve=$preserveChrome mini=$keepMini fs=$keepFs " +
                "sameDoc=$sameDoc strategy=$navStrategy pip=$keepPip)",
        )
        playerSession.setActive(true)
        if (sameDoc) {
            // Primary: same-document YouTube SPA / player API transition.
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "navigateWatch")
                    .put("url", playUrl)
                    .put("videoId", id)
                    .put("strategy", navStrategy)
                    .put("windowMs", 20_000),
            )
        } else {
            playerSession.loadUri(playUrl)
        }
        if (keepMini) {
            miniPlayer = true
            applyPlayerLayout()
            sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "mini"))
            scheduleMiniTransform()
        } else if (keepFs || (keepPip && fullscreen)) {
            fullscreen = true
            // DOM fullscreen dies on navigateWatch/loadUri (no user gesture to
            // re-enter). Stay immersive via native fit for the rest of this
            // landscape session so queue advance never drops out of fullscreen.
            nativeVideoFit = true
            hideSystemBars()
            applyPlayerLayout()
            scheduleVideoFitTransform()
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "enterFullscreen")
                    .put("requestYoutube", false)
                    .put("alreadyFullscreen", geckoFullscreen),
            )
            // Re-assert immersive chrome after YT tears down DOM FS mid-load.
            listOf(400L, 1200L, 2500L).forEach { delay ->
                playerHost.postDelayed({
                    if (!playerOpen || miniPlayer || !fullscreen) return@postDelayed
                    hideSystemBars()
                    if (nativeVideoFit) scheduleVideoFitTransform()
                }, delay)
            }
        } else {
            applyPlayerLayout()
            // Enter immersive fullscreen immediately when already landscape.
            applyOrientation(resources.configuration)
        }
        bindHelper(playerSession)
        armForcePlay(if (preserveChrome) "advance" else "open")
        if (!sameDoc) {
            scheduleTrustedTapFallbacks(if (preserveChrome) "advanceLoadUri" else "openLoadUri")
        }
        // Keep the native pull-down hit target above a reloading GeckoView.
        if (!miniPlayer && !fullscreen) {
            playerDragHandle.visibility = View.VISIBLE
            playerDragHandle.bringToFront()
        }
    }

    private fun armForcePlay(reason: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        forcePlayUntilElapsed = now + 20_000L
        forcePlayArmed = true
        userPausedPlayback = false
        val gen = ++playAttemptGeneration
        Log.i(
            TAG,
            "forcePlay arm reason=$reason until=+20s gen=$gen expected=$expectedVideoId " +
                "strategy=$navStrategy",
        )
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "armPlay")
                .put("expectedVideoId", expectedVideoId ?: "")
                .put("windowMs", 20_000)
                .put("strategy", navStrategy),
        )
        // Kick play without a readiness gate; disarm as soon as playing confirms.
        listOf(400L, 1000L, 2500L, 5000L, 9000L, 15000L).forEach { delay ->
            playerHost.postDelayed({
                if (gen != playAttemptGeneration) return@postDelayed
                if (userPausedPlayback || !forcePlayArmed) return@postDelayed
                if (playing) {
                    disarmForcePlay("armPlaying@$delay")
                    return@postDelayed
                }
                maybeForcePlay("arm@$delay")
            }, delay)
        }
    }

    private fun disarmForcePlay(reason: String) {
        if (!forcePlayArmed && forcePlayUntilElapsed == 0L) return
        forcePlayArmed = false
        forcePlayUntilElapsed = 0L
        playAttemptGeneration += 1
        Log.i(TAG, "forcePlay disarm reason=$reason expected=$expectedVideoId")
        sendHelper(
            playerSession,
            JSONObject().put("type", "clearArmPlay").put("reason", reason),
        )
    }

    private fun maybeForcePlay(reason: String) {
        if (!playerOpen) return
        if (userPausedPlayback || !forcePlayArmed) return
        if (playing) {
            disarmForcePlay("alreadyPlaying:$reason")
            return
        }
        Log.i(
            TAG,
            "forcePlay try reason=$reason mini=$miniPlayer fs=$fullscreen " +
                "pip=${isInPictureInPictureMode} expected=$expectedVideoId " +
                "strategy=$navStrategy playingHint=$playing",
        )
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "play")
                .put("expectedVideoId", expectedVideoId ?: "")
                .put("reason", reason)
                .put("strategy", navStrategy),
        )
        try {
            geckoMedia?.play()
        } catch (_: Exception) {
        }
        startPlaybackService()
    }

    /**
     * Ask the helper for the large-play-button rect, then synthesize a trusted
     * tap through [GeckoSession.getPanZoomController] in the GeckoView's own
     * untransformed content space (works in mini / PiP / screen-off).
     */
    private fun scheduleTrustedTapFallbacks(reason: String) {
        if (navStrategy == STRATEGY_SPA ||
            navStrategy == STRATEGY_LOADBYID ||
            navStrategy == STRATEGY_LINKCLICK ||
            navStrategy == STRATEGY_PUSHSTATE
        ) {
            // Isolated nav strategies: do not add tap fallbacks unless chain/playbtn/trustedtap.
            if (navStrategy != STRATEGY_TRUSTEDTAP && navStrategy != STRATEGY_PLAYBTN) return
        }
        val gen = playAttemptGeneration
        val delays = when (navStrategy) {
            STRATEGY_TRUSTEDTAP -> listOf(600L, 1500L, 3500L, 7000L)
            STRATEGY_PLAYBTN -> listOf(500L, 1200L, 3000L)
            else -> listOf(1200L, 3000L, 7000L, 12000L)
        }
        delays.forEach { delay ->
            playerHost.postDelayed({
                if (gen != playAttemptGeneration) return@postDelayed
                if (userPausedPlayback || !forcePlayArmed || playing) return@postDelayed
                sendHelper(
                    playerSession,
                    JSONObject()
                        .put("type", "requestPlayButtonRect")
                        .put("expectedVideoId", expectedVideoId ?: ""),
                )
                playerHost.postDelayed({
                    if (gen != playAttemptGeneration) return@postDelayed
                    if (userPausedPlayback || !forcePlayArmed || playing) return@postDelayed
                    if (navStrategy == STRATEGY_PLAYBTN) {
                        maybeForcePlay("playbtn@$delay")
                    } else {
                        dispatchTrustedPlayTap("$reason@$delay")
                    }
                }, 120L)
            }, delay)
        }
    }

    private fun dispatchTrustedPlayTap(reason: String) {
        if (!playerOpen || !forcePlayArmed || playing || userPausedPlayback) return
        val rect = lastPlayButtonRect
        val view = playerView
        val cssX: Float
        val cssY: Float
        if (rect != null && rect.has("centerX") && rect.has("centerY")) {
            cssX = rect.optDouble("centerX").toFloat()
            cssY = rect.optDouble("centerY").toFloat()
        } else {
            // Center of the untransformed GeckoView surface.
            cssX = (view.width.takeIf { it > 0 } ?: expandedPlayerW).toFloat() / 2f
            cssY = (view.height.takeIf { it > 0 } ?: expandedPlayerH).toFloat() / 2f
        }
        // Content CSS px map 1:1 onto the GeckoView's untransformed local space.
        val x = cssX.coerceIn(1f, (view.width.takeIf { it > 0 } ?: 2) - 1f)
        val y = cssY.coerceIn(1f, (view.height.takeIf { it > 0 } ?: 2) - 1f)
        Log.i(
            TAG,
            "trustedTap reason=$reason x=$x y=$y view=${view.width}x${view.height} " +
                "mini=$miniPlayer fs=$fullscreen pip=${isInPictureInPictureMode} " +
                "rect=${rect ?: "-"}",
        )
        // Suppress pull-to-collapse for the synthetic tap window.
        suppressFullscreenUntilElapsed =
            android.os.SystemClock.elapsedRealtime() + 800L
        val downTime = SystemClock.uptimeMillis()
        val panZoom = playerSession.panZoomController
        try {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
            panZoom.onTouchEvent(down)
            down.recycle()
            val up = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, x, y, 0)
            panZoom.onTouchEvent(up)
            up.recycle()
        } catch (error: Exception) {
            Log.w(TAG, "trustedTap failed: ${error.message}")
        }
        // Also ask the page-context player to play in case the tap hit chrome.
        maybeForcePlay("trustedTap:$reason")
    }

    private fun collapsePlayer() {
        if (!playerOpen) return
        if (!miniPlayer) captureFitBaseFromPlayerView()
        Log.i(
            TAG,
            "collapsePlayer playing=$playing view=${expandedPlayerW}x$expandedPlayerH " +
                "fitBase=${fitBaseW}x$fitBaseH diag=$lastVideoDiag",
        )
        miniPlayer = true
        // Collapse must not depend on leftover landscape/PiP fit state.
        cancelNativeVideoFit()
        fullscreen = false
        fullscreenReachedLandscape = false
        holdPortraitFullscreen = false
        showSystemBars()
        // Ignore the gecko onFullScreen=true that YouTube often emits right after
        // the dock resize — a downward swipe must only collapse.
        suppressFullscreenUntilElapsed = android.os.SystemClock.elapsedRealtime() + 1500L
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        // Do not clearGeckoFullscreen() here — if YT emits FS during the swipe,
        // clearing in the same frame blacks the mini strip. Deferred in onFullScreen.
        playerSession.setActive(true)
        applyPlayerLayout()
        // TextureView often stays black after long GONE during FS/PiP; rebind.
        // Do not restore/overwrite browse scroll — the feed was left in place.
        refreshBrowseSurface()
        restoreBrowseChrome()
        // Mini is a native clip/scale. Do not restyle the watch page.
        sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "mini"))
        // Recompute after layout + after transient gecko FS settles.
        scheduleMiniTransform()
        // Second pass after layout: FS/PiP can leave the browse TextureView blank
        // until the next attach cycle.
        playerHost.post {
            if (!miniPlayer) return@post
            refreshBrowseSurface()
            restoreBrowseChrome()
        }
        playerHost.postDelayed({
            if (!miniPlayer) return@postDelayed
            refreshBrowseSurface()
            restoreBrowseChrome()
        }, 250L)
    }

    private fun cancelNativeVideoFit() {
        videoFitGeneration += 1
        nativeVideoFit = false
    }

    private fun restoreBrowseChrome() {
        if (playerOpen && !miniPlayer) return
        if (bottomBar.selectedItemId == R.id.tab_queue) {
            showQueuePanel()
        } else {
            queuePanel.visibility = View.GONE
            browseView.visibility = View.VISIBLE
            browseView.bringToFront()
        }
        if (playerOpen) playerHost.bringToFront()
        bottomBar.bringToFront()
    }

    private fun refreshBrowseSurface() {
        browseView.visibility = View.VISIBLE
        browseSession.setActive(true)
        try {
            // Re-attach so the TextureView gets a fresh compositor surface after
            // being GONE through landscape / PiP cycles.
            if (browseView.session == browseSession) {
                browseView.releaseSession()
            }
            browseView.setSession(browseSession)
        } catch (e: Exception) {
            Log.w(TAG, "refreshBrowseSurface: ${e.message}")
            try {
                browseView.setSession(browseSession)
            } catch (e2: Exception) {
                Log.w(TAG, "refreshBrowseSurface retry: ${e2.message}")
            }
        }
        browseView.invalidate()
        browseView.requestLayout()
    }

    private fun expandPlayer() {
        if (!playerOpen) return
        miniPlayer = false
        suppressFullscreenUntilElapsed = 0L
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
        geckoFullscreen = false
        fullscreenReachedLandscape = false
        holdPortraitFullscreen = false
        cancelNativeVideoFit()
        suppressFullscreenUntilElapsed = 0L
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        showSystemBars()
        playerSession.loadUri("about:blank")
        applyPlayerLayout()
        refreshBrowseSurface()
        stopService(Intent(this, PlaybackService::class.java))
    }

    private fun applyPlayerLayout() {
        val params = playerHost.layoutParams as ConstraintLayout.LayoutParams
        val density = resources.displayMetrics.density
        if (!playerOpen) {
            playerHost.visibility = View.GONE
            playerDragHandle.visibility = View.GONE
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            miniChrome.visibility = View.GONE
            resetPlayerViewLayout()
            bottomBar.bringToFront()
            return
        }
        playerHost.visibility = View.VISIBLE
        if (fullscreen) {
            // Immersive: hide custom chrome for both manual and landscape fullscreen.
            browseView.visibility = View.GONE
            bottomBar.visibility = View.GONE
            queuePanel.visibility = View.GONE
            miniChrome.visibility = View.GONE
            playerDragHandle.visibility = View.GONE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            if (nativeVideoFit) {
                // Same trick as mini: keep the watch GeckoView at portrait expanded
                // size and scale/clip the video rect into the immersive host.
                val keepW = when {
                    fitBaseW > 0 -> fitBaseW
                    expandedPlayerW > 0 -> expandedPlayerW
                    else -> ViewGroup.LayoutParams.MATCH_PARENT
                }
                val keepH = when {
                    fitBaseH > 0 -> fitBaseH
                    expandedPlayerH > 0 -> expandedPlayerH
                    else -> ViewGroup.LayoutParams.MATCH_PARENT
                }
                val pvLp = (playerView.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(keepW, keepH)
                pvLp.width = keepW
                pvLp.height = keepH
                pvLp.gravity = Gravity.TOP or Gravity.START
                playerView.layoutParams = pvLp
                scheduleVideoFitTransform()
            } else {
                resetPlayerViewLayout()
            }
            playerHost.bringToFront()
        } else if (miniPlayer) {
            browseView.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            miniChrome.visibility = View.VISIBLE
            playerDragHandle.visibility = View.GONE
            val miniH = (72 * density).toInt()
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = miniH
            params.topToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToTop = R.id.bottomBar
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            // Keep the watch GeckoView at its expanded size so YouTube does not
            // reflow or pause; the host clips and the view is scaled onto the dock.
            val keepW = when {
                fitBaseW > 0 -> fitBaseW
                expandedPlayerW > 0 -> expandedPlayerW
                else -> ViewGroup.LayoutParams.MATCH_PARENT
            }
            val keepH = when {
                fitBaseH > 0 -> fitBaseH
                expandedPlayerH > 0 -> expandedPlayerH
                else -> ViewGroup.LayoutParams.MATCH_PARENT
            }
            val pvLp = (playerView.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(keepW, keepH)
            pvLp.width = keepW
            pvLp.height = keepH
            pvLp.gravity = Gravity.TOP or Gravity.START
            playerView.layoutParams = pvLp
            miniTitle.text = currentTitle
            updateMiniPlayButton()
            playerHost.bringToFront()
            bottomBar.bringToFront()
            scheduleMiniTransform()
        } else {
            browseView.visibility = View.GONE
            bottomBar.visibility = View.VISIBLE
            miniChrome.visibility = View.GONE
            playerDragHandle.visibility = View.VISIBLE
            resetPlayerViewLayout()
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = R.id.bottomBar
            params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            playerHost.bringToFront()
            playerDragHandle.bringToFront()
            bottomBar.bringToFront()
            playerHost.post {
                if (playerView.width > 0 && playerView.height >= playerView.width) {
                    expandedPlayerW = playerView.width
                    expandedPlayerH = playerView.height
                    // Only seed fitBase once — later immersive exits change insets and
                    // must not poison the landscape/mini crop mapping.
                    if (fitBaseW <= 0 || fitBaseH <= 0) {
                        fitBaseW = expandedPlayerW
                        fitBaseH = expandedPlayerH
                    }
                }
            }
        }
        playerHost.layoutParams = params
    }

    private fun resetPlayerViewLayout() {
        playerView.scaleX = 1f
        playerView.scaleY = 1f
        playerView.translationX = 0f
        playerView.translationY = 0f
        playerView.pivotX = 0f
        playerView.pivotY = 0f
        val pvLp = (playerView.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        pvLp.width = ViewGroup.LayoutParams.MATCH_PARENT
        pvLp.height = ViewGroup.LayoutParams.MATCH_PARENT
        pvLp.gravity = Gravity.TOP or Gravity.START
        playerView.layoutParams = pvLp
        val chromeLp = (miniChrome.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        chromeLp.width = ViewGroup.LayoutParams.MATCH_PARENT
        chromeLp.height = ViewGroup.LayoutParams.MATCH_PARENT
        chromeLp.marginStart = 0
        miniChrome.layoutParams = chromeLp
    }

    private fun scheduleMiniTransform() {
        if (!miniPlayer || !playerOpen) return
        playerHost.post { applyMiniTransform() }
        playerHost.postDelayed({ applyMiniTransform() }, 120L)
        playerHost.postDelayed({ applyMiniTransform() }, 400L)
        playerHost.postDelayed({ applyMiniTransform() }, 900L)
    }

    private fun scheduleVideoFitTransform() {
        if (!nativeVideoFit || !fullscreen || !playerOpen) return
        val gen = videoFitGeneration
        val run = Runnable {
            if (gen != videoFitGeneration) return@Runnable
            applyVideoFitTransform()
        }
        playerHost.post(run)
        playerHost.postDelayed(run, 120L)
        playerHost.postDelayed(run, 400L)
        playerHost.postDelayed(run, 900L)
    }

    private fun videoCropCss(): FloatArray {
        // left, top, w, h, innerW, innerH, viewW, viewH
        val viewW = when {
            fitBaseW > 0 -> fitBaseW.toFloat()
            expandedPlayerW > 0 -> expandedPlayerW.toFloat()
            else -> playerView.width.toFloat()
        }
        val viewH = when {
            fitBaseH > 0 -> fitBaseH.toFloat()
            expandedPlayerH > 0 -> expandedPlayerH.toFloat()
            else -> playerView.height.toFloat()
        }
        val innerW = when {
            hasStableMiniCrop && videoInnerW > 1f -> videoInnerW
            else -> viewW
        }
        val innerH = when {
            hasStableMiniCrop && videoInnerH > 1f -> videoInnerH
            else -> viewH
        }
        val cssLeft = if (hasStableMiniCrop) videoCssLeft else 0f
        // Unstable crop at y=0 paints the YouTube header into the mini strip.
        // Skip a typical mobile header (~48–56 CSS px) until a real video rect arrives.
        val cssTop = when {
            hasStableMiniCrop -> videoCssTop
            videoCssTop > 1f -> videoCssTop
            else -> 56f.coerceAtMost(innerH * 0.12f)
        }
        val cssW = when {
            hasStableMiniCrop && videoCssW > 1f -> videoCssW
            else -> innerW
        }
        val cssH = when {
            hasStableMiniCrop && videoCssH > 1f -> videoCssH
            else -> cssW * 9f / 16f
        }
        return floatArrayOf(cssLeft, cssTop, cssW, cssH, innerW, innerH, viewW, viewH)
    }

    private fun applyMiniTransform() {
        if (!miniPlayer || !playerOpen) return
        val hostH = playerHost.height.takeIf { it > 0 } ?: return
        val crop = videoCropCss()
        val cssLeft = crop[0]
        val cssTop = crop[1]
        val cssW = crop[2]
        val cssH = crop[3]
        val innerW = crop[4]
        val innerH = crop[5]
        val viewW = crop[6]
        val viewH = crop[7]
        if (viewW <= 1f || viewH <= 1f) return
        val leftPx = cssLeft * (viewW / innerW)
        val topPx = cssTop * (viewH / innerH)
        val videoPxH = (cssH * (viewH / innerH)).coerceAtLeast(1f)
        val scale = hostH / videoPxH
        playerView.pivotX = 0f
        playerView.pivotY = 0f
        playerView.scaleX = scale
        playerView.scaleY = scale
        playerView.translationX = -leftPx * scale
        playerView.translationY = -topPx * scale
        val stripW = (cssW * (viewW / innerW) * scale).toInt().coerceAtLeast((hostH * 16) / 9)
        val chromeLp = (miniChrome.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        chromeLp.width = ViewGroup.LayoutParams.MATCH_PARENT
        chromeLp.height = ViewGroup.LayoutParams.MATCH_PARENT
        chromeLp.marginStart = stripW
        chromeLp.gravity = Gravity.TOP or Gravity.START
        miniChrome.layoutParams = chromeLp
        Log.i(
            TAG,
            "miniTransform scale=$scale strip=$stripW hostH=$hostH stable=$hasStableMiniCrop " +
                "video=${cssW}x$cssH@$cssLeft,$cssTop $lastVideoDiag",
        )
    }

    private fun applyVideoFitTransform() {
        if (!nativeVideoFit || !fullscreen || !playerOpen || miniPlayer) return
        val hostW = playerHost.width.takeIf { it > 0 } ?: return
        val hostH = playerHost.height.takeIf { it > 0 } ?: return
        val crop = videoCropCss()
        val cssLeft = crop[0]
        val cssTop = crop[1]
        val cssW = crop[2]
        val cssH = crop[3]
        val innerW = crop[4]
        val innerH = crop[5]
        val viewW = crop[6]
        val viewH = crop[7]
        if (viewW <= 1f || viewH <= 1f) return
        val leftPx = cssLeft * (viewW / innerW)
        val topPx = cssTop * (viewH / innerH)
        val videoPxW = (cssW * (viewW / innerW)).coerceAtLeast(1f)
        val videoPxH = (cssH * (viewH / innerH)).coerceAtLeast(1f)
        // PiP: fill the window (cover). Sensor landscape: show the full video centered (contain).
        val cover = isInPictureInPictureMode
        val scale = if (cover) {
            maxOf(hostW / videoPxW, hostH / videoPxH)
        } else {
            minOf(hostW / videoPxW, hostH / videoPxH)
        }
        playerView.pivotX = 0f
        playerView.pivotY = 0f
        playerView.scaleX = scale
        playerView.scaleY = scale
        playerView.translationX = (hostW - videoPxW * scale) / 2f - leftPx * scale
        playerView.translationY = (hostH - videoPxH * scale) / 2f - topPx * scale
        Log.i(
            TAG,
            "videoFit cover=$cover scale=$scale host=${hostW}x$hostH " +
                "video=${cssW}x$cssH@$cssLeft,$cssTop stable=$hasStableMiniCrop $lastVideoDiag",
        )
    }

    fun playNextFromQueue(reason: String = "manual") {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < autoAdvancingUntilElapsed) {
            Log.i(TAG, "autoAdvance skipped (in-flight) reason=$reason")
            return
        }
        val next = queueStore.playNext()
        if (next == null) {
            Log.i(TAG, "autoAdvance none reason=$reason queue=${queueStore.snapshot().size}")
            return
        }
        // Long enough to cover navigateWatch + YT DOM FS teardown in landscape.
        autoAdvancingUntilElapsed = now + 12_000L
        expectedVideoId = next.videoId
        currentTitle = next.title
        // End-arm consumed by this advance; successor starts clean.
        endReachedForVideoId = null
        Log.i(
            TAG,
            "autoAdvance reason=$reason next=${next.videoId} " +
                "mini=$miniPlayer fs=$fullscreen pip=${isInPictureInPictureMode} " +
                "remaining=${queueStore.snapshot().size}",
        )
        // Keep mini / immersive / PiP chrome; queue advance must not bounce UI.
        openPlayer(next.url, preserveChrome = true)
        maybeForcePlay("advanceImmediate")
    }

    fun playFromNotification() {
        userPausedPlayback = false
        disarmForcePlay("notificationPlay")
        playing = true
        updateMiniPlayButton()
        geckoMedia?.play()
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "play")
                .put("expectedVideoId", expectedVideoId ?: "")
                .put("reason", "notification"),
        )
        startPlaybackService()
    }

    fun pauseFromNotification() {
        userPausedPlayback = true
        disarmForcePlay("notificationPause")
        playing = false
        updateMiniPlayButton()
        geckoMedia?.pause()
        sendHelper(playerSession, JSONObject().put("type", "pause"))
        startPlaybackService()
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
        // Lock portrait mapping before the system shrinks the activity.
        captureFitBaseFromPlayerView()
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        enterPictureInPictureMode(params)
    }

    /** Remember portrait watch-page GeckoView size for mini/native-fit crops. */
    private fun captureFitBaseFromPlayerView() {
        val w = playerView.width
        val h = playerView.height
        if (w <= 0 || h <= 0) return
        if (h >= w) {
            expandedPlayerW = w
            expandedPlayerH = h
            if (fitBaseW <= 0 || fitBaseH <= 0) {
                fitBaseW = w
                fitBaseH = h
            }
        } else if (expandedPlayerW <= 0) {
            expandedPlayerW = w
            expandedPlayerH = h
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            miniPlayer = false
            fullscreen = true
            nativeVideoFit = true
            applyPlayerLayout()
            sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "pip"))
            // Ensure playback continues after the Home-triggered pause race.
            playing = true
            geckoMedia?.play()
            sendHelper(playerSession, JSONObject().put("type", "play"))
            startPlaybackService()
            scheduleVideoFitTransform()
        } else if (playerOpen) {
            fullscreen = false
            cancelNativeVideoFit()
            fullscreenReachedLandscape = false
            holdPortraitFullscreen = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            showSystemBars()
            applyPlayerLayout()
            sendHelper(playerSession, JSONObject().put("type", "setUiMode").put("mode", "expanded"))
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
        if (fullscreen && landscape) {
            fullscreenReachedLandscape = true
            // Sensor path stays on FULL_SENSOR. Button path keeps SENSOR_LANDSCAPE
            // locked — unlocking here caused a ~1s portrait bounce that auto-exited.
            if (!holdPortraitFullscreen &&
                requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            ) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            }
            if (nativeVideoFit) scheduleVideoFitTransform()
        }
        if (
            !fullscreen &&
            OrientationPolicy.shouldEnterFullscreen(landscape, playerOpen && !miniPlayer)
        ) {
            enterFullscreen(requestYoutube = true, fromGecko = false)
        } else if (
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = landscape,
                fullscreen = fullscreen,
                holdPortraitFullscreen = holdPortraitFullscreen,
            ) && !isInPictureInPictureMode
        ) {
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

    private fun enterFullscreen(requestYoutube: Boolean = true, fromGecko: Boolean = false) {
        if (!playerOpen) return
        if (miniPlayer ||
            android.os.SystemClock.elapsedRealtime() < suppressFullscreenUntilElapsed
        ) {
            Log.i(TAG, "enterFullscreen ignored (mini/suppressed)")
            clearGeckoFullscreen()
            return
        }
        val already = fullscreen
        // Sensor rotation cannot satisfy DOM fullscreen's user-gesture requirement.
        // Fit the video with the native scale/clip used for mini instead.
        val sensorNative = !fromGecko && isLandscape() && !geckoFullscreen
        Log.i(
            TAG,
            "enterFullscreen requestYoutube=$requestYoutube fromGecko=$fromGecko " +
                "sensorNative=$sensorNative already=$already landscape=${isLandscape()} " +
                "horizontal=${horizontalVideo()} diag=$lastVideoDiag",
        )
        fullscreen = true
        miniPlayer = false
        if (fromGecko) {
            // Manual YouTube FS paints the video; do not apply native fit.
            nativeVideoFit = false
            holdPortraitFullscreen = true
            if (!already) fullscreenReachedLandscape = false
            if (horizontalVideo() && !isLandscape()) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else if (sensorNative || isLandscape()) {
            nativeVideoFit = true
            fullscreenReachedLandscape = true
            holdPortraitFullscreen = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            captureFitBaseFromPlayerView()
        } else {
            nativeVideoFit = false
            holdPortraitFullscreen = true
            if (!already) fullscreenReachedLandscape = false
            if (horizontalVideo()) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        hideSystemBars()
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        // Hide pull-handle only. Never request YouTube FS for sensor (gesture fails).
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "enterFullscreen")
                .put("requestYoutube", fromGecko.not() && requestYoutube && !geckoFullscreen && !nativeVideoFit)
                .put("alreadyFullscreen", fromGecko || geckoFullscreen),
        )
        if (nativeVideoFit) scheduleVideoFitTransform()
    }

    private fun exitFullscreen() {
        val wasFullscreen = fullscreen
        Log.i(TAG, "exitFullscreen was=$wasFullscreen geckoFs=$geckoFullscreen landscape=${isLandscape()}")
        fullscreen = false
        cancelNativeVideoFit()
        fullscreenReachedLandscape = false
        holdPortraitFullscreen = false
        // Force portrait chrome when leaving FS so YT's exit button cannot leave us
        // stuck in landscape with immersive bars hidden.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        showSystemBars()
        clearGeckoFullscreen()
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        if (wasFullscreen || playerOpen) {
            sendHelper(playerSession, JSONObject().put("type", "exitFullscreen"))
        }
        // Re-enable sensor after the portrait settle so later rotates work again.
        playerHost.postDelayed({
            if (!fullscreen) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            }
        }, 400L)
    }

    private fun clearGeckoFullscreen() {
        if (!geckoFullscreen) return
        try {
            playerSession.exitFullScreen()
        } catch (e: Exception) {
            Log.w(TAG, "exitFullScreen ignored: ${e.message}")
        }
        geckoFullscreen = false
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
        debugHookReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            debugHookReceiver = null
        }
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
        const val ACTION_DEBUG_SEEK_NEAR_END = "app.youview.DEBUG_SEEK_NEAR_END"
        const val ACTION_DEBUG_STRATEGY = "app.youview.DEBUG_STRATEGY"
        const val ACTION_DEBUG_QUEUE = "app.youview.DEBUG_QUEUE"
        const val ACTION_DEBUG_PROBE = "app.youview.DEBUG_PROBE"

        const val STRATEGY_CHAIN = "chain"
        const val STRATEGY_SPA = "spa"
        const val STRATEGY_LOADBYID = "loadbyid"
        const val STRATEGY_LINKCLICK = "linkclick"
        const val STRATEGY_PUSHSTATE = "pushstate"
        const val STRATEGY_PLAYBTN = "playbtn"
        const val STRATEGY_TRUSTEDTAP = "trustedtap"
        const val STRATEGY_LOADURI = "loaduri"

        var instance: MainActivity? = null

        /** Reject document.title placeholders like "YouTube". */
        fun sanitizeTitle(raw: String?): String {
            val t = raw?.removeSuffix(" - YouTube")?.trim().orEmpty()
            if (t.isBlank() || t.equals("YouTube", ignoreCase = true)) return ""
            return t
        }
    }
}
