package app.youview

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.MenuItemCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoPreferenceController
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
    private lateinit var pipCover: View
    private lateinit var playerDragHandle: View
    private lateinit var miniTouchShield: View
    private lateinit var miniChrome: View
    private lateinit var miniTitle: TextView
    private lateinit var btnMiniPlay: ImageButton
    private lateinit var bottomBar: BottomNavigationView
    private lateinit var queuePanel: View
    private lateinit var queueEmpty: TextView
    private lateinit var queueStore: QueueStore
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var updateChecker: UpdateChecker
    private lateinit var prefs: YouViewPrefs
    private lateinit var avatarStore: AccountAvatarStore
    private lateinit var positionStore: PlaybackPositionStore
    private var queueDragActive = false
    private var queueItemTouchHelper: ItemTouchHelper? = null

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
    /**
     * App-owned PiP latch. Android's [isInPictureInPictureMode] can lag after
     * return; we clear this in onPictureInPictureModeChanged(false) and whenever
     * a safety net sees Android already out of PiP.
     */
    private var appInPip = false
    /** Skip TextureView rebind briefly after PiP (releaseSession can ANR on focus). */
    private var suppressSurfaceRebindUntilElapsed = 0L
    /** Snapshot of GeckoView / fit chrome before PiP so exit can restore exactly. */
    private var pipSavedChrome: PipSavedChrome? = null
    /** Bumped to cancel in-flight PiP→landscape layout waits. */
    private var pipExitLayoutGeneration = 0
    /**
     * Set when [enterPip] calls [enterPictureInPictureMode]. Cleared in
     * onPictureInPictureModeChanged. Distinguishes sync enter vs setAutoEnterEnabled.
     */
    private var pipManualEnterAttempted = false
    /** Last PiP enter path logged: enterPictureInPictureMode | autoEnterEnabled | … */
    private var lastPipEnterPath = ""
    /** Bumped to cancel size-driven layout arms (PiP / exit / rotation / Back). */
    private var sizeLayoutGeneration = 0
    private var sizeLayoutListener: View.OnLayoutChangeListener? = null
    private var lastSizeLayoutW = -1
    private var lastSizeLayoutH = -1
    /** PiP-only: refill whenever GeckoView size actually moves after enter. */
    private var pipGeckoSizeListener: View.OnLayoutChangeListener? = null
    private var lastPipGeckoW = -1
    private var lastPipGeckoH = -1
    private var lastPipFillW = -1
    private var lastPipFillH = -1
    private var pipFillGeneration = 0
    private var pipFillStableRecheck: Runnable? = null
    /** Caps PiP refill when CSS still disagrees with GeckoView size. */
    private var pipGeckoMismatchRetries = 0
    /** Caps TextureView/GeckoDisplay surface recreates while stuck in PiP. */
    private var pipCompositorForceRetries = 0
    private var pipAfterForceFill: Runnable? = null
    /**
     * CSS viewport (window.innerWidth) can stay on landscape-FS size even when
     * GeckoDisplay surfaceBounds already match the PiP View. Recovery tries
     * public GeckoView 162 nudges in order and logs which one clears the stale
     * viewport.
     */
    private var cssViewportFixGen = 0
    private var cssViewportFixStep = -1
    private var cssViewportFixReason = ""
    private var cssViewportStaleSinceElapsed = 0L
    private var cssViewportFixVerify: Runnable? = null
    private var cssViewportFixArm: Runnable? = null
    /**
     * Trials showed view-size-nudge fixes most cases; when it does not, only
     * reattach worked (walking the middle chain just prolonged the black window).
     */
    private val cssViewportFixMechanisms = listOf(
        "view-size-nudge",
        "reattach",
    )
    /** Landscape FS enter: nudge once, then reattach if CSS viewport still stale. */
    private var fsCssViewportRecoveries = 0
    private var fsCssViewportPendingEnter: Runnable? = null
    /**
     * Cold-start / first landscape FS: GeckoView (or host) can lay out shorter
     * than the display while CSS still "fits" that short view. Recover immersive
     * + layout before accepting youtubeFullscreenOk.
     */
    private var fsDisplayCoverRecoveries = 0
    private var fsDisplayCoverPending: Runnable? = null
    /** Block local-resume seeks briefly after PiP exit (stale near-zero samples). */
    private var suppressLocalResumeUntilElapsed = 0L
    /**
     * After PiP exit, mediaSession often emits a transient pause while chrome
     * resets. Resume instead of sticky-pausing until this elapsed time.
     */
    private var ignorePipExitPauseUntilElapsed = 0L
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
    /**
     * After exit from manual FS started in portrait (or when already upright),
     * keep USER_PORTRAIT until the phone is upright so SENSOR_LANDSCAPE cannot
     * leave the display stuck landscape.
     */
    private var lockPortraitAfterFsExit = false
    /**
     * After exit while the sensor is still landscape: do not force portrait
     * (avoids the 0.7–1.1s portrait snap). Block auto re-entry until the next
     * portrait orientation change.
     */
    private var suppressFullscreenUntilPortrait = false
    /** Bumped to cancel in-flight post-exit / post-PiP layout repair retries. */
    private var layoutRepairGeneration = 0
    /** True while a spaced repair schedule is outstanding (ok cancels it). */
    private var layoutRepairActive = false
    /** Armed reason prefix; only matching videoSizeCheck ok cancels the cycle. */
    private var layoutRepairArmedReason = ""
    /** True until a matching ok arrives; triggers recover after the cycle ends. */
    private var layoutRepairAwaitingOk = false
    /** Sensor FS requested before the media element is ready — retry when playing. */
    private var pendingSensorFullscreen = false
    /** True when the current sensor FS enter was deferred until media ready. */
    private var sensorFullscreenDeferred = false
    /** Ignore transient video-pause → userPaused right after playbackConfirmed. */
    private var playbackConfirmedAtElapsed = 0L
    /** Extra grace during orientation / FS exit so YT's rotate-pause is not sticky. */
    private var ignoreUserPauseUntilElapsed = 0L
    /** True after we captured a portrait watch-page video rect suitable for mini crop. */
    private var hasStableMiniCrop = false
    /**
     * Fallback only: scale/clip the watch-page video when real YouTube / DOM
     * fullscreen could not be entered (sensor landscape / queue advance).
     * Manual YouTube FS (fromGecko) leaves this false so YT paints itself.
     */
    private var nativeVideoFit = false
    /** Bumped to cancel in-flight delayed video-fit posts after collapse/exit. */
    private var videoFitGeneration = 0
    /** Bumped to cancel pending native-fit fullscreen fallbacks. */
    private var fullscreenAttemptGeneration = 0
    /** Helper reported YouTube CSS / button fullscreen (may or may not be DOM FS). */
    private var youtubeFullscreenOk = false
    /** Last real finger touch on the player surface (not synthetic FS taps). */
    private var lastPlayerUserTouchElapsed = 0L
    /** True while we inject a synthetic MotionEvent for the FS button. */
    /** After Back exits FS, ignore a collapse that races the same gesture. */
    private var suppressCollapseUntilElapsed = 0L
    /** Ignore transient gecko DOM FS drops right after we request enter. */
    private var ignoreGeckoFsExitUntilElapsed = 0L
    /** Debounced portrait exit runnable (cancels if landscape returns). */
    private var pendingPortraitExit: Runnable? = null
    /** Cached readback of full-screen-api.allow-trusted-requests-only. */
    private var fullscreenTrustedOnlyPref: Boolean? = null
    /** Avoid applying the local resume seek more than once per open. */
    private var resumeSeekAppliedForId: String? = null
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
    /** Channel / artist line for the system media card. */
    private var currentArtist: String = ""
    private var playbackPositionSec: Double = 0.0
    private var playbackDurationSec: Double = 0.0
    /** ElapsedRealtime when [playbackPositionSec] was last taken from media/helper. */
    private var playbackPositionUpdatedAtElapsed = 0L
    private var lastMediaNotifyElapsed = 0L
    private var mediaPositionTickerPosted = false
    private val mediaPositionTicker = object : Runnable {
        override fun run() {
            mediaPositionTickerPosted = false
            if (!playerOpen) return
            if (playing && !userPausedPlayback) {
                // Ask the helper for a fresh currentTime/channel, then republish.
                sendHelper(playerSession, JSONObject().put("type", "reportState"))
                startPlaybackService(throttle = false)
            }
            scheduleMediaPositionTicker()
        }
    }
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
    /** Dedupes duplicate external browser launches (redirect + onNewSession). */
    private var lastExternalOpenUrl: String? = null
    private var lastExternalOpenElapsed = 0L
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
    ) { granted ->
        Log.i(TAG, "POST_NOTIFICATIONS granted=$granted")
        if (granted && playerOpen) startPlaybackService(force = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        setContentView(R.layout.activity_main)
        bindViews()
        prefs = YouViewPrefs(this)
        LocaleHelper.apply(prefs.uiLanguage)
        avatarStore = AccountAvatarStore(this)
        positionStore = PlaybackPositionStore(this)
        queueStore = QueueStore(File(filesDir, "queue.json"))
        updateChecker = UpdateChecker(this)
        ThumbnailLoader.prefetch(queueStore.snapshot().map { it.videoId })
        setupQueue()
        setupSessions()
        setupUi()
        applyCachedLibraryAvatar()
        applyTabVisibility(selectFirstVisible = savedInstanceState == null)
        applySensorOrientationPolicy()
        handleIncoming(intent)
        // GeckoSessions are always new after recreate — never leave browse empty
        // (blank/white page after locale change was caused by skipping load when
        // savedInstanceState != null).
        ensureBrowseContent(savedInstanceState)
        restorePlayerIfNeeded(savedInstanceState)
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
     * adb shell am broadcast -a app.youview.DEBUG_SEEK_NEAR_END -p io.github.awajsbro.youview.debug
     * adb shell am broadcast -a app.youview.DEBUG_QUEUE -p io.github.awajsbro.youview.debug --es ids "id1,id2,id3"
     * adb shell am broadcast -a app.youview.DEBUG_OPEN_SETTINGS -p io.github.awajsbro.youview.debug
     * adb shell am broadcast -a app.youview.DEBUG_ENTER_FULLSCREEN -p io.github.awajsbro.youview.debug
     * adb shell am broadcast -a app.youview.DEBUG_DUMP_FULLSCREEN -p io.github.awajsbro.youview.debug
     * adb shell am broadcast -a app.youview.DEBUG_MEDIA_SESSION -p io.github.awajsbro.youview.debug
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
                        ThumbnailLoader.prefetch(ids)
                        refreshQueue()
                    }
                    ACTION_DEBUG_OPEN_SETTINGS -> {
                        Log.i(TAG, "debugOpenSettings")
                        openYouViewSettings()
                    }
                    ACTION_DEBUG_ENTER_FULLSCREEN -> {
                        Log.i(TAG, "debugEnterFullscreen playerOpen=$playerOpen")
                        if (!playerOpen || miniPlayer) return
                        enterFullscreen(requestYoutube = true, fromGecko = false)
                    }
                    ACTION_DEBUG_DUMP_FULLSCREEN -> {
                        Log.i(
                            TAG,
                            "debugDumpFullscreen playerOpen=$playerOpen fs=$fullscreen " +
                                "geckoFs=$geckoFullscreen youtubeOk=$youtubeFullscreenOk " +
                                "nativeFit=$nativeVideoFit holdPortrait=$holdPortraitFullscreen " +
                                "scale=${playerView.scaleX} " +
                                "playerView=${playerView.width}x${playerView.height} " +
                                "host=${playerHost.width}x${playerHost.height}",
                        )
                        if (!playerOpen) return
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "dumpFullscreen")
                                .put("reason", "debug-hook"),
                        )
                    }
                    ACTION_DEBUG_MEDIA_SESSION -> {
                        val livePos = estimatedPlaybackPositionSec()
                        Log.i(
                            TAG,
                            "debugMediaSession playerOpen=$playerOpen playing=$playing " +
                                "id=$currentVideoId title=${currentTitle.take(40)} " +
                                "artist=${currentArtist.take(40)} " +
                                "pos=${livePos}s cached=${playbackPositionSec}s " +
                                "dur=${playbackDurationSec}s " +
                                "queue=${queueStore.snapshot().size} " +
                                "notifPerm=${notificationPermissionGranted()}",
                        )
                        if (playerOpen) {
                            sendHelper(playerSession, JSONObject().put("type", "reportState"))
                            startPlaybackService(force = true)
                        }
                    }
                }
            }
        }
        debugHookReceiver = receiver
        val filter = android.content.IntentFilter().apply {
            addAction(ACTION_DEBUG_SEEK_NEAR_END)
            addAction(ACTION_DEBUG_QUEUE)
            addAction(ACTION_DEBUG_OPEN_SETTINGS)
            addAction(ACTION_DEBUG_ENTER_FULLSCREEN)
            addAction(ACTION_DEBUG_DUMP_FULLSCREEN)
            addAction(ACTION_DEBUG_MEDIA_SESSION)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, android.content.Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        Log.i(
            TAG,
            "test hooks enabled: $ACTION_DEBUG_SEEK_NEAR_END $ACTION_DEBUG_QUEUE " +
                "$ACTION_DEBUG_OPEN_SETTINGS $ACTION_DEBUG_ENTER_FULLSCREEN " +
                "$ACTION_DEBUG_DUMP_FULLSCREEN $ACTION_DEBUG_MEDIA_SESSION " +
                "nav=$STRATEGY_PLAINLINK",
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
        // Track real user touches so in-player pause sticks during force-play grace.
        playerView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_UP
            ) {
                lastPlayerUserTouchElapsed = SystemClock.elapsedRealtime()
            }
            false
        }
        playerHost = findViewById(R.id.playerHost)
        pipCover = findViewById(R.id.pipCover)
        playerDragHandle = findViewById(R.id.playerDragHandle)
        miniTouchShield = findViewById(R.id.miniTouchShield)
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
                    pushPrefsToHelper()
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
                val userInitiated =
                    request.hasUserGesture ||
                        request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW

                // Description links: youtube.com/redirect?q=… or direct external http(s).
                // Deny so the current page / playback stay untouched.
                val external = UrlPolicy.externalBrowserUrl(uri)
                if (external != null) {
                    if (userInitiated) {
                        runOnUiThread { openInExternalBrowser(external) }
                    } else {
                        Log.i(
                            TAG,
                            "blocked navigation (no gesture) ${UrlPolicy.describeForLog(uri)}",
                        )
                    }
                    return GeckoResult.deny()
                }

                if (!UrlPolicy.isAllowed(uri)) {
                    Log.i(TAG, "blocked navigation ${UrlPolicy.describeForLog(uri)}")
                    if (userInitiated) {
                        runOnUiThread {
                            Toast.makeText(
                                this@MainActivity,
                                R.string.blocked_navigation,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    return GeckoResult.deny()
                }
                // v16 bug: feed taps often arrive as isDirectNavigation=true or as
                // SPA LocationChange only. Always divert watch URLs out of browse.
                if (browsing && UrlPolicy.isWatchUrl(uri)) {
                    val id = UrlPolicy.videoId(uri)
                    val now = SystemClock.elapsedRealtime()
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
                // target=_blank external links — open the system browser, no popup session.
                val external = UrlPolicy.externalBrowserUrl(uri)
                if (external != null) {
                    runOnUiThread { openInExternalBrowser(external) }
                    return null
                }
                if (!UrlPolicy.isAllowed(uri)) {
                    Log.i(TAG, "blocked new-session ${UrlPolicy.describeForLog(uri)}")
                    return null
                }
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
                    // Gecko DOM FS ≠ YouTube chrome. Keep immersive layout but do
                    // NOT mark youtubeFullscreenOk until the helper confirms
                    // ytp-fullscreen / exit-control.
                    if (nativeVideoFit && youtubeFullscreenOk) {
                        Log.i(TAG, "gecko DOM FS — dropping nativeVideoFit (YT chrome ok)")
                        cancelNativeVideoFit()
                    }
                    enterFullscreen(requestYoutube = false, fromGecko = true)
                    // Ask helper whether this is real YT FS; if not, exit bare DOM FS
                    // and make one bounded YouTube-handler retry (no tap storm).
                    playerHost.postDelayed({
                        if (!geckoFullscreen || youtubeFullscreenOk) return@postDelayed
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "dumpFullscreen")
                                .put("reason", "gecko-dom-fs"),
                        )
                    }, 200L)
                    playerHost.postDelayed({
                        if (!playerOpen || miniPlayer || !fullscreen) return@postDelayed
                        if (youtubeFullscreenOk) return@postDelayed
                        if (!geckoFullscreen) return@postDelayed
                        Log.i(TAG, "gecko DOM FS without YT chrome — exit DOM FS, retry YT handler")
                        ignoreGeckoFsExitUntilElapsed =
                            android.os.SystemClock.elapsedRealtime() + 2_000L
                        clearGeckoFullscreen()
                        focusPlayerSession()
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "enterFullscreen")
                                .put("requestYoutube", true)
                                .put("alreadyFullscreen", false)
                                .put("resetBudget", false)
                                .put("reason", "after-bare-dom-fs")
                                .put("surfaceWidth", playerView.width)
                                .put("surfaceHeight", playerView.height),
                        )
                    }, 700L)
                } else if (fullscreen && !isInPictureInPictureMode) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    // Queue advance reloads the watch page and YT drops DOM FS;
                    // keep immersive chrome while we re-request real FS / fallback.
                    if (now < autoAdvancingUntilElapsed || (nativeVideoFit && isLandscape())) {
                        Log.i(
                            TAG,
                            "ignore gecko fullscreen exit during advance/nativeFit " +
                                "advance=${now < autoAdvancingUntilElapsed} nativeFit=$nativeVideoFit",
                        )
                        return
                    }
                    // Rotation / deferred enter often drops DOM FS while still
                    // landscape — do not tear down immersive / lock portrait.
                    if (now < ignoreGeckoFsExitUntilElapsed && isLandscape()) {
                        Log.i(TAG, "ignore transient gecko FS exit (enter window, landscape)")
                        return
                    }
                    // Still chasing real YT chrome after a media-ready deferred enter —
                    // a bare DOM drop must not abort the attempt.
                    if (!youtubeFullscreenOk && isLandscape() && !nativeVideoFit) {
                        Log.i(TAG, "ignore gecko FS exit while awaiting YT chrome")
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
                    Log.i(TAG, "gecko mediaSession activated")
                    // Prefer helper play after canplay; media session play is a backup.
                    if (!playing && !userPausedPlayback) {
                        try {
                            mediaSession.play()
                        } catch (_: Exception) {
                        }
                        maybeForcePlay("mediaActivated")
                    }
                    startPlaybackService()
                }
            }

            override fun onMetadata(
                session: GeckoSession,
                mediaSession: MediaSession,
                meta: MediaSession.Metadata,
            ) {
                if (session != playerSession) return
                geckoMedia = mediaSession
                val title = sanitizeTitle(meta.title)
                val artist = meta.artist?.trim().orEmpty()
                if (title.isNotBlank()) {
                    applyKnownTitle(title)
                }
                if (artist.isNotBlank()) {
                    currentArtist = artist
                }
                Log.i(
                    TAG,
                    "gecko mediaMetadata title=${title.take(40)} artist=${artist.take(40)}",
                )
                startPlaybackService()
            }

            override fun onPositionState(
                session: GeckoSession,
                mediaSession: MediaSession,
                state: MediaSession.PositionState,
            ) {
                if (session != playerSession) return
                geckoMedia = mediaSession
                if (state.duration.isFinite() && state.duration > 0) {
                    playbackDurationSec = state.duration
                }
                if (state.position.isFinite() && state.position >= 0) {
                    notePlaybackPosition(state.position)
                }
                // Throttle notification churn; PlaybackState still estimates between ticks.
                startPlaybackService(throttle = true)
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                geckoMedia = mediaSession
                // Do not disarm here: after pushState the URL can already show the
                // new id while the OLD media is still playing. Wait for
                // playbackConfirmed (expected getVideoData id + ~1s progress).
                // In-player play must clear sticky pause — never actively re-pause.
                if (userPausedPlayback) {
                    Log.i(TAG, "mediaSession onPlay clears userPaused (in-page play) diag=$lastVideoDiag")
                    userPausedPlayback = false
                }
                playing = true
                updateMiniPlayButton()
                startPlaybackService(force = true)
                scheduleMediaPositionTicker()
                publishPipParams("mediaPlay")
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                val now = android.os.SystemClock.elapsedRealtime()
                val msSinceTouch =
                    if (lastPlayerUserTouchElapsed > 0L) now - lastPlayerUserTouchElapsed else null
                val userTouch = UserPausePolicy.isUserInitiated(
                    reason = "video-pause",
                    msSinceTrustedInput = msSinceTouch,
                )
                val inPip = appInPip || isInPictureInPictureMode
                val pipExitGrace = now < ignorePipExitPauseUntilElapsed
                Log.i(
                    TAG,
                    "mediaSession pause mini=$miniPlayer pip=$inPip pipExitGrace=$pipExitGrace " +
                        "forcePlayArmed=$forcePlayArmed userPaused=$userPausedPlayback " +
                        "forcePlay=${now < forcePlayUntilElapsed} userTouch=$userTouch " +
                        "msSinceTouch=$msSinceTouch diag=$lastVideoDiag",
                )
                // Home / system gestures while PiP (and the chrome-reset blip right
                // after PiP exit) must not sticky-pause playback.
                // Prefer appInPip — Activity.isInPictureInPictureMode can lag.
                if (inPip || forcePlayArmed || pipExitGrace) {
                    Log.i(
                        TAG,
                        "forcePlay resume after mediaSession pause reason=" +
                            if (pipExitGrace && !inPip) "pipExitPauseResume" else "mediaPauseResume",
                    )
                    playing = true
                    userPausedPlayback = false
                    try {
                        mediaSession.play()
                    } catch (_: Exception) {
                    }
                    sendHelper(
                        playerSession,
                        JSONObject()
                            .put("type", "play")
                            .put("expectedVideoId", expectedVideoId ?: "")
                            .put("reason", if (pipExitGrace && !inPip) "pipExitPauseResume" else "mediaPauseResume")
                            .put("force", true),
                    )
                    startPlaybackService(force = true)
                    return
                }
                // A user pause must always stick — never resume over it.
                if (userPausedPlayback || userTouch) {
                    userPausedPlayback = true
                    playing = false
                    disarmForcePlay("mediaSessionUserPause")
                    updateMiniPlayButton()
                    startPlaybackService(force = true)
                    return
                }
                // Transient pause right after confirm / during orientation exit /
                // queue advance — do not sticky-lock as a user pause.
                if (inUserPauseGrace()) {
                    Log.i(TAG, "mediaSession pause ignored (grace) diag=$lastVideoDiag")
                    playing = false
                    updateMiniPlayButton()
                    startPlaybackService(force = true)
                    return
                }
                userPausedPlayback = true
                playing = false
                disarmForcePlay("mediaSessionPause")
                updateMiniPlayButton()
                startPlaybackService(force = true)
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                if (session != playerSession) return
                if (userPausedPlayback) {
                    playing = false
                    startPlaybackService()
                    return
                }
                if (forcePlayArmed) {
                    maybeForcePlay("mediaStop")
                    return
                }
                playing = false
                startPlaybackService()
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
        // Native fallback (no page DOM): long-press Vous / You opens settings.
        bottomBar.post { bindLibraryTabLongPress() }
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
        miniTouchShield.setOnClickListener {
            if (miniPlayer) expandPlayer()
        }
        // Swallow touches so the docked GeckoView never receives YouTube HUD taps.
        miniTouchShield.setOnTouchListener { _, event ->
            if (!miniPlayer) return@setOnTouchListener false
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                expandPlayer()
            }
            true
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
            onStartDrag = { holder ->
                if (holder.bindingAdapterPosition > 0) {
                    queueItemTouchHelper?.startDrag(holder)
                }
            },
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = queueAdapter
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0,
        ) {
            override fun isLongPressDragEnabled(): Boolean = true

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ): Int {
                // Now-playing (index 0) is pinned.
                if (viewHolder.bindingAdapterPosition == 0) return 0
                return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                if (from == 0 || to == 0) return false
                if (!queueStore.move(from, to)) return false
                queueAdapter.moveItem(from, to)
                Log.i(TAG, "queueReorder from=$from to=$to")
                return true
            }

            override fun canDropOver(
                recyclerView: RecyclerView,
                current: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean = target.bindingAdapterPosition > 0

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                queueDragActive = actionState == ItemTouchHelper.ACTION_STATE_DRAG
                if (queueDragActive) Log.i(TAG, "queueDrag start")
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                queueDragActive = false
                Log.i(TAG, "queueDrag end")
                // Sync labels / empty state without interrupting mid-drag.
                refreshQueue()
            }
        }
        queueItemTouchHelper = ItemTouchHelper(callback).also { it.attachToRecyclerView(list) }
        refreshQueue()
    }

    private fun refreshQueue() {
        if (queueDragActive) {
            Log.i(TAG, "refreshQueue skipped (drag active)")
            return
        }
        val items = queueStore.snapshot()
        ThumbnailLoader.prefetch(items.map { it.videoId })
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
                "openYouViewSettings",
                "helperReady",
                "prefsAck",
                "commentFilter",
                "accountAvatar",
            )
        ) {
            return
        }
        when (type) {
            "openYouViewSettings" -> {
                Log.i(TAG, "helper openYouViewSettings")
                openYouViewSettings()
            }
            "helperReady" -> {
                Log.i(TAG, "helperReady — pushing prefs")
                pushPrefsToHelper()
            }
            "prefsAck" -> {
                Log.i(
                    TAG,
                    "prefsAck hideShortsShelves=${json.optBoolean("hideShortsShelves")} " +
                        "hiddenShelves=${json.optInt("hiddenShelves", -1)}",
                )
            }
            "commentFilter" -> {
                val tags = json.optJSONArray("candidateTags")
                Log.i(
                    TAG,
                    "commentFilter total=${json.optInt("total")} visible=${json.optInt("visible")} " +
                        "query=${json.optString("query")} candidateTags=${tags ?: "[]"}",
                )
            }
            "accountAvatar" -> {
                val url = json.optString("url")
                val signedIn = json.optBoolean("signedIn", url.isNotBlank())
                Log.i(TAG, "accountAvatar signedIn=$signedIn url=${url.take(80)}")
                if (!signedIn || url.isBlank()) {
                    avatarStore.clear()
                    applyLibraryAvatar(avatarStore.defaultIcon(), tinted = true)
                } else {
                    avatarStore.update(url) { drawable ->
                        applyLibraryAvatar(drawable, tinted = false)
                    }
                }
            }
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
                    Log.i(
                        TAG,
                        "helper openWatch $url start=${UrlPolicy.startSeconds(url)} " +
                            "scrollY=$lastBrowseScrollY",
                    )
                    openPlayer(url)
                }
            }
            "fullscreenPath" -> {
                if (fromBrowse) return
                val path = json.optString("path")
                val ok = json.optBoolean("ok", false)
                val youtubeFs = json.optBoolean("youtubeFs", false)
                Log.i(
                    TAG,
                    "fullscreenPath path=$path ok=$ok youtubeFs=$youtubeFs " +
                        "domFs=${json.optBoolean("domFs")} detail=${json.optString("detail")}",
                )
                val detail = json.optString("detail")
                val domFs = json.optBoolean("domFs", false)
                val realOk = youtubeFs && (
                    path == "already" || path.endsWith("-verify")
                    ) && (
                    detail.contains("player-container") ||
                        (domFs && detail.contains("exitIcon=true"))
                    )
                if (realOk) {
                    onYoutubeFullscreenConfirmed("path:$path")
                } else if (path.endsWith("-verify")) {
                    Log.i(
                        TAG,
                        "fullscreen verify rejected path=$path youtubeFs=$youtubeFs " +
                            "domFs=$domFs detail=$detail",
                    )
                }
            }
            "fullscreenDump" -> {
                if (fromBrowse) return
                val videoRect = json.optJSONObject("videoRect")
                Log.i(
                    TAG,
                    "fullscreenDump reason=${json.optString("reason")} " +
                        "youtubeFs=${json.optBoolean("youtubeFs")} " +
                        "exitIcon=${json.optBoolean("exitIcon")} " +
                        "domFs=${json.optBoolean("domFs")} apiFs=${json.opt("apiFs")} " +
                        "fsEl=${json.optString("fullscreenElement")} " +
                        "classes=${json.optString("playerClasses").take(120)} " +
                        "player=${json.optJSONObject("playerRect")} " +
                        "video=$videoRect " +
                        "button=${json.optJSONObject("button")} " +
                        "viewport=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "uiMode=${json.optString("uiMode")} " +
                        "nativeFit=$nativeVideoFit geckoFs=$geckoFullscreen " +
                        "youtubeOk=$youtubeFullscreenOk scale=${playerView.scaleX}",
                )
                val fsEl = json.optString("fullscreenElement")
                val realOk = YoutubeFullscreenPolicy.isRealMobileFullscreen(
                    fullscreenElementId = fsEl,
                    exitIconVisible = json.optBoolean("exitIcon", false),
                    domFullscreen = json.optBoolean("domFs", false),
                ) || (
                    json.optBoolean("youtubeFs", false) &&
                        !YoutubeFullscreenPolicy.isBarePlayerApiFullscreen(fsEl) &&
                        (fsEl.contains("player-container") || json.optBoolean("domFs", false))
                    )
                val cssOk = !fullscreen || appInPip || cssViewportMatchesPlayerView(json)
                val videoFills = fullscreenVideoFillsViewport(json)
                if (realOk && fullscreen && !appInPip && (!cssOk || !videoFills)) {
                    Log.i(
                        TAG,
                        "fullscreenDump chrome ok but layout stale cssOk=$cssOk " +
                            "videoFills=$videoFills " +
                            "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                            "pv=${playerView.width}x${playerView.height} " +
                            "video=$videoRect reason=${json.optString("reason")}",
                    )
                    recoverFullscreenCssViewport(
                        reason = "dump-stale:${json.optString("reason")}",
                        resendEnter = true,
                    )
                } else if (realOk) {
                    onYoutubeFullscreenConfirmed("dump:${json.optString("reason")}")
                } else if (json.optBoolean("youtubeFs", false) &&
                    YoutubeFullscreenPolicy.isBarePlayerApiFullscreen(fsEl)
                ) {
                    Log.i(TAG, "fullscreenDump ignore bare movie_player FS fsEl=$fsEl")
                }
                val badSize = videoRect != null && (
                    videoRect.optDouble("height", -1.0) < 2.0 ||
                        videoRect.optDouble("top", 0.0) < -8.0
                    )
                if (badSize && fullscreen && !appInPip) {
                    requestPlayerResize("dump-bad-size:${json.optString("reason")}")
                }
            }
            "cssViewportStaleBeforeFs" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "cssViewportStaleBeforeFs reason=${json.optString("reason")} " +
                        "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "surface=${json.opt("surfaceWidth")}x${json.opt("surfaceHeight")} " +
                        "pv=${playerView.width}x${playerView.height}",
                )
                if (!fullscreen || appInPip || youtubeFullscreenOk) return
                recoverFullscreenCssViewport(
                    reason = "before-fs:${json.optString("reason")}",
                    resendEnter = true,
                )
            }
            "videoSizeCheck" -> {
                if (fromBrowse) return
                val ok = json.optBoolean("ok", false)
                val detail = json.optString("detail")
                Log.i(
                    TAG,
                    "videoSizeCheck reason=${json.optString("reason")} ok=$ok " +
                        "detail=$detail " +
                        "player=${json.optJSONObject("playerRect")} " +
                        "video=${json.optJSONObject("videoRect")} " +
                        "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "surface=${json.opt("surfaceWidth")}x${json.opt("surfaceHeight")} " +
                        "vv=${json.opt("visualViewportW")}x${json.opt("visualViewportH")} " +
                        "dpr=${json.opt("devicePixelRatio")} " +
                        "uiMode=${json.optString("uiMode")} " +
                        "scale=${playerView.scaleX} tx=${playerView.translationX} " +
                        "pv=${playerView.width}x${playerView.height}",
                )
                val pipCssStale = appInPip && (
                    !cssViewportMatchesPlayerView(json) ||
                        detail == "pip-stale-viewport" ||
                        detail == "pip-gecko-mismatch"
                    )
                val fixReason = json.optString("reason")
                if (ok && appInPip && !pipCssStale) {
                    hidePipCoverOverlay()
                    // Log whenever a recovery cycle ends — the fill/check that
                    // first reports ok often uses reason after-css-fix:… and used
                    // to clear state before cssViewportFix# arrived (no FIXED log).
                    if (cssViewportFixStep >= 0) {
                        val mechanism = cssViewportFixMechanisms
                            .getOrNull(cssViewportFixStep)
                            ?: fixReason.substringAfterLast(':').ifBlank { "unknown" }
                        Log.i(
                            TAG,
                            "pip css viewport FIXED by mechanism=$mechanism " +
                                "step=$cssViewportFixStep reason=$fixReason " +
                                "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                                "pv=${playerView.width}x${playerView.height} " +
                                "surfaceBounds=${pipSurfaceBoundsLog()}",
                        )
                        clearCssViewportFixState(success = true)
                    } else if (cssViewportStaleSinceElapsed > 0L) {
                        cssViewportStaleSinceElapsed = 0L
                    }
                }
                if (pipCssStale) {
                    Log.i(
                        TAG,
                        "pip css viewport stale inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                            "vv=${json.opt("visualViewportW")}x${json.opt("visualViewportH")} " +
                            "dpr=${json.opt("devicePixelRatio")} " +
                            "pv=${playerView.width}x${playerView.height} " +
                            "surfaceBounds=${pipSurfaceBoundsLog()} " +
                            "compositorMatch=${pipCompositorMatchesView()} " +
                            "detail=$detail reason=$fixReason " +
                            "fixStep=$cssViewportFixStep",
                    )
                    // Surface can already match View (bd6d349 trials) while CSS
                    // innerWidth stays landscape — recover the CSS viewport.
                    if (fixReason.startsWith("cssViewportFix#")) {
                        advanceCssViewportFix("still-stale:$fixReason")
                    } else {
                        notePipCssViewportStale("size-check:$detail")
                    }
                    val w = playerView.width
                    val h = playerView.height
                    if (w >= 2 && h >= 2 &&
                        !pipCompositorMatchesView() &&
                        pipGeckoMismatchRetries < 2
                    ) {
                        pipGeckoMismatchRetries += 1
                        forcePipGeckoCompositorSize("size-check-surface")
                    }
                } else if (!ok && appInPip && (
                    detail == "pip-offset" ||
                        detail == "undersized" ||
                        detail == "outside-viewport"
                    )
                ) {
                    val w = playerView.width
                    val h = playerView.height
                    if (w >= 2 && h >= 2) {
                        applyPipLayoutForSurface(w, h, "size-check:$detail")
                    }
                } else if (!ok && (
                    detail == "video-zero" ||
                        detail == "outside-player" ||
                        detail == "outside-viewport" ||
                        detail == "undersized" ||
                        detail == "undersized-viewport"
                    )
                ) {
                    // Never resize during PiP — MATCH_PARENT churn pauses playback.
                    if (!appInPip && !miniPlayer) {
                        requestPlayerResize("size-check:$detail")
                    }
                } else if (ok && layoutRepairActive) {
                    val checkReason = json.optString("reason")
                    // Only stop when THIS cycle's check passes — a stale ok from
                    // an earlier expanded/pip check used to cancel within 20ms.
                    if (layoutRepairArmedReason.isNotEmpty() &&
                        (checkReason == layoutRepairArmedReason ||
                            checkReason.startsWith("$layoutRepairArmedReason#"))
                    ) {
                        Log.i(
                            TAG,
                            "layout repair ok — cancel pending retries reason=$checkReason",
                        )
                        layoutRepairGeneration += 1
                        layoutRepairActive = false
                        layoutRepairAwaitingOk = false
                    }
                }
            }
            "layoutRecover" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "layoutRecover method=${json.optString("method")} " +
                        "reason=${json.optString("reason")} " +
                        "detail=${json.optString("detail")} " +
                        "t=${json.opt("t")} paused=${json.opt("paused")}",
                )
            }
            "playbackChromeReset" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "playbackChromeReset reason=${json.optString("reason")} " +
                        "target=${json.optString("targetMode")} " +
                        "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "pv=${playerView.width}x${playerView.height}",
                )
            }
            "pipViewportSettled" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "pipViewportSettled reason=${json.optString("reason")} " +
                        "how=${json.optString("how")} " +
                        "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "surface=${json.opt("surfaceWidth")}x${json.opt("surfaceHeight")} " +
                        "pv=${playerView.width}x${playerView.height} " +
                        "surfaceBounds=${pipSurfaceBoundsLog()}",
                )
                if (appInPip) {
                    if (!cssViewportMatchesPlayerView(json)) {
                        notePipCssViewportStale("pipViewportSettled")
                    } else {
                        // Cover drops when videoSizeCheck reports ok; safety here too.
                        playerHost.postDelayed({ hidePipCoverOverlay() }, 80L)
                    }
                }
            }
            "playerLayoutDump" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "playerLayoutDump reason=${json.optString("reason")} " +
                        "inner=${json.opt("innerWidth")}x${json.opt("innerHeight")} " +
                        "vv=${json.opt("visualViewportW")}x${json.opt("visualViewportH")} " +
                        "dpr=${json.opt("devicePixelRatio")} " +
                        "player=${json.optJSONObject("playerRect")} " +
                        "video=${json.optJSONObject("videoRect")} " +
                        "container=${json.optJSONObject("containerRect")} " +
                        "classes=${json.optString("playerClasses").take(160)} " +
                        "htmlClass=${json.optString("htmlClass").take(120)} " +
                        "uiMode=${json.optString("uiMode")} " +
                        "scale=${playerView.scaleX},${playerView.scaleY} " +
                        "pv=${playerView.width}x${playerView.height} " +
                        "host=${playerHost.width}x${playerHost.height} " +
                        "tx=${playerView.translationX},${playerView.translationY} " +
                        "pivot=${playerView.pivotX},${playerView.pivotY} " +
                        "fitBase=${fitBaseW}x$fitBaseH nativeFit=$nativeVideoFit " +
                        "path=$lastPipEnterPath",
                )
            }
            "userPlay" -> {
                if (fromBrowse) return
                Log.i(TAG, "userPlay reason=${json.optString("reason")} id=${json.optString("videoId")}")
                userPausedPlayback = false
                playing = true
                maybeEnterPendingSensorFullscreen()
                updateMiniPlayButton()
                startPlaybackService()
            }
            "clearLocalResume" -> {
                if (fromBrowse) return
                val id = json.optString("videoId").ifBlank { currentVideoId.orEmpty() }
                if (id.isBlank()) return
                Log.i(
                    TAG,
                    "clearLocalResume id=$id reason=${json.optString("reason")} " +
                        "t=${json.opt("currentTime")}",
                )
                positionStore.clear(id)
                resumeSeekAppliedForId = id
            }
            "userInput" -> {
                if (fromBrowse) return
                // Home / system gestures while PiP must not look like an in-player
                // pause tap after we return.
                if (appInPip || isInPictureInPictureMode) return
                lastPlayerUserTouchElapsed = android.os.SystemClock.elapsedRealtime()
            }
            "userPause" -> {
                if (fromBrowse) return
                val reason = json.optString("reason")
                val pauseId = json.optString("videoId")
                // PiP entry / visibility churn often emits video-pause; keep playing.
                if (appInPip || isInPictureInPictureMode) {
                    if (reason != "notification") {
                        Log.i(TAG, "userPause ignored (pip) reason=$reason id=$pauseId")
                        playing = true
                        userPausedPlayback = false
                        try {
                            geckoMedia?.play()
                        } catch (_: Exception) {
                        }
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "play")
                                .put("expectedVideoId", expectedVideoId ?: "")
                                .put("reason", "pipPauseResume")
                                .put("force", true),
                        )
                        startPlaybackService(force = true)
                        return
                    }
                }
                // Ending-clip / load / advance pauses must not sticky-lock the
                // successor — especially the race right after openPlayer.
                // A pause that follows a real player touch always sticks.
                if (shouldIgnoreTransientUserPause(reason, pauseId)) {
                    Log.i(
                        TAG,
                        "userPause ignored (advance/grace) reason=$reason id=$pauseId " +
                            "expected=$expectedVideoId",
                    )
                    return
                }
                Log.i(TAG, "userPause reason=$reason id=$pauseId")
                userPausedPlayback = true
                playing = false
                disarmForcePlay("userPause")
                updateMiniPlayButton()
                startPlaybackService(force = true)
                rememberCurrentPosition(force = true)
            }
            "pauseUndone" -> {
                if (fromBrowse) return
                Log.w(
                    TAG,
                    "pauseUndone detail=${json.optString("detail")} " +
                        "msSincePause=${json.opt("msSincePause")} " +
                        "msSinceForcePlay=${json.opt("msSinceForcePlay")} " +
                        "id=${json.optString("videoId")}",
                )
            }
            "forcePlayApplied" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "forcePlayApplied reason=${json.optString("reason")} " +
                        "id=${json.optString("videoId")} t=${json.opt("currentTime")} " +
                        "detail=${json.optString("detail")}",
                )
            }
            "seekApplied" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "seekApplied ok=${json.optBoolean("ok")} seconds=${json.opt("seconds")} " +
                        "error=${json.optString("error")} id=${json.optString("videoId")}",
                )
            }
            "seekTrace" -> {
                if (fromBrowse) return
                Log.i(
                    TAG,
                    "seekTrace caller=${json.optString("caller")} blocked=${json.optBoolean("blocked")} " +
                        "from=${json.opt("from")} to=${json.opt("to")} " +
                        "reason=${json.optString("reason")} uiMode=${json.optString("uiMode")} " +
                        "pip=$appInPip",
                )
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
                if (added) ThumbnailLoader.prefetch(listOf(id))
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
                        "method=${json.optString("method")} " +
                        "playerState=${json.opt("playerState")}",
                )
            }
            "playbackConfirmed" -> {
                if (fromBrowse) return
                val id = json.optString("videoId")
                val currentTime = json.optDouble("currentTime", 0.0)
                Log.i(
                    TAG,
                    "playbackConfirmed id=$id expected=$expectedVideoId t=$currentTime " +
                        "reason=${json.optString("reason")} playerState=${json.opt("playerState")}",
                )
                if (expectedVideoId != null && id != expectedVideoId) return
                playing = true
                userPausedPlayback = false
                playbackConfirmedAtElapsed = android.os.SystemClock.elapsedRealtime()
                maybeEnterPendingSensorFullscreen()
                if (currentTime.isFinite() && currentTime >= 0) {
                    notePlaybackPosition(currentTime)
                }
                disarmForcePlay("playbackConfirmed")
                updateMiniPlayButton()
                startPlaybackService(force = true)
                scheduleMediaPositionTicker()
            }
            "strategyLog" -> {
                val step = json.optString("step")
                val detail = json.optString("detail")
                Log.i(
                    TAG,
                    "strategy step=$step detail=$detail " +
                        "strategy=${json.optString("strategy")} id=${json.optString("videoId")}",
                )
                // Cold open: both armPlay messages can land before the new
                // document's helper/bridge is up — re-send the remaining window.
                if (
                    !fromBrowse &&
                    step == "bridge" &&
                    detail == "ready" &&
                    forcePlayArmed &&
                    !userPausedPlayback
                ) {
                    resendArmPlay("bridge-ready")
                }
            }
            "navOutcome" -> {
                if (fromBrowse) return
                val ok = json.optBoolean("ok", false)
                val method = json.optString("method")
                val skipNav = json.optBoolean("skipNav", false)
                Log.i(
                    TAG,
                    "navOutcome ok=$ok method=$method skipNav=$skipNav " +
                        "error=${json.optString("error")} strategy=${json.optString("strategy")} " +
                        "current=${json.optString("currentId")} next=${json.optString("videoId")}",
                )
                if (!ok) {
                    // plainlink verify failed — cold loadUri + playVideo watchdog.
                    val id = json.optString("videoId").ifBlank { expectedVideoId.orEmpty() }
                    val start = json.optInt("startSeconds", 0).takeIf { it > 0 }
                        ?: UrlPolicy.startSeconds(json.optString("url"))
                    if (id.isNotBlank()) {
                        val fallback = UrlPolicy.watchUrl(id, start)
                        Log.i(TAG, "navOutcome fallback loadUri id=$id start=$start url=$fallback")
                        playerSession.setActive(true)
                        playerSession.loadUri(fallback)
                        armForcePlay("navFallback")
                    }
                }
            }
            "pauseDiag" -> {
                if (fromBrowse) return
                rememberVideoDiag(json)
                val pauseId = json.optString("videoId")
                if (
                    json.optBoolean("userPaused", false) &&
                    !shouldIgnoreTransientUserPause("video-pause", pauseId)
                ) {
                    userPausedPlayback = true
                    playing = false
                    disarmForcePlay("pauseDiag")
                    updateMiniPlayButton()
                }
                Log.i(
                    TAG,
                    "pauseDiag mini=$miniPlayer fs=$fullscreen geckoFs=$geckoFullscreen " +
                        "userPaused=$userPausedPlayback $lastVideoDiag",
                )
            }
            "videoChanged", "videoState" -> {
                if (fromBrowse) return
                val id = json.optString("videoId")
                val title = sanitizeTitle(json.optString("title"))
                val pageUrl = json.optString("url")
                val watchUrl = UrlPolicy.canonicalWatchUrl(pageUrl)
                    ?: if (id.isNotBlank()) UrlPolicy.watchUrl(id) else ""
                if (id.isNotBlank()) {
                    handlePlayerVideoId(
                        id,
                        watchUrl.ifBlank { UrlPolicy.watchUrl(id) },
                        source = type,
                        title = title,
                    )
                    // Never apply a foreign/stale title onto the new now-playing row.
                    if (id == currentVideoId || id == expectedVideoId) {
                        applyKnownTitle(title)
                    }
                }
                // Trust the page's paused bit over a stale native playing flag.
                if (json.has("playing") && (id.isBlank() || id == currentVideoId || id == expectedVideoId)) {
                    val pagePlaying = json.optBoolean("playing")
                    val inPipNow = appInPip || isInPictureInPictureMode
                    if (inPipNow && !userPausedPlayback) {
                        // PiP keeps playing even when the page briefly reports paused;
                        // media session must stay STATE_PLAYING while position advances.
                        playing = true
                    } else if (pagePlaying && userPausedPlayback) {
                        // In-player play: clear sticky pause so chrome matches media.
                        userPausedPlayback = false
                        playing = true
                    } else if (!pagePlaying && playing && !forcePlayArmed && !inUserPauseGrace()) {
                        userPausedPlayback = true
                        playing = false
                    } else if (!userPausedPlayback) {
                        playing = pagePlaying
                    }
                }
                val channel = json.optString("channel").trim()
                if (channel.isNotBlank() && (id.isBlank() || id == currentVideoId || id == expectedVideoId)) {
                    currentArtist = channel
                }
                updateMiniPlayButton()
                rememberVideoDiag(json)
                val currentTime = json.optDouble("currentTime", Double.NaN)
                val duration = json.optDouble("duration", Double.NaN)
                if (id.isNotBlank() && id == currentVideoId) {
                    val advancing =
                        android.os.SystemClock.elapsedRealtime() < autoAdvancingUntilElapsed
                    // Shared player can still report the previous clip's time under
                    // the new id for a moment — never persist or resume that.
                    val staleCrossIdPosition =
                        advancing && currentTime.isFinite() && currentTime > 15.0
                    if (currentTime.isFinite() && !staleCrossIdPosition) {
                        notePlaybackPosition(currentTime)
                        positionStore.remember(id, currentTime, duration)
                    } else if (staleCrossIdPosition) {
                        Log.i(
                            TAG,
                            "skip stale position during advance id=$id t=$currentTime " +
                                "expected=$expectedVideoId",
                        )
                    }
                    if (duration.isFinite() && duration > 0) {
                        playbackDurationSec = duration
                    }
                    if (!advancing) {
                        maybeApplyLocalResume(id, currentTime, duration)
                    }
                    // Position ticks must refresh the media session even when throttled
                    // metadata would otherwise skip — use a shorter throttle for ticks.
                    val isTick = json.optBoolean("tick", false)
                    startPlaybackService(
                        throttle = type == "videoState" && !isTick,
                        force = isTick && playing,
                    )
                    if (playing) scheduleMediaPositionTicker()
                }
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
        // Always sync from QueueStore before display — avoid a one-frame stale list.
        refreshQueue()
    }

    private fun bindLibraryTabLongPress() {
        if (!::bottomBar.isInitialized) return
        val itemView = bottomBar.findViewById<View>(R.id.tab_library) ?: return
        itemView.setOnLongClickListener {
            Log.i(TAG, "library tab long-press → settings")
            openYouViewSettings()
            true
        }
    }

    private fun rememberVideoDiag(json: JSONObject) {
        val diag = json.optJSONObject("diag") ?: return
        val rect = diag.optJSONObject("rect")
        val innerW = diag.optDouble("innerWidth", videoInnerW.toDouble()).toFloat()
        val innerH = diag.optDouble("innerHeight", videoInnerH.toDouble()).toFloat()
        val prevW = videoPixelW
        val prevH = videoPixelH
        videoPixelW = diag.optInt("videoWidth", videoPixelW)
        videoPixelH = diag.optInt("videoHeight", videoPixelH)
        lastVideoDiag = diag.toString()
        if (videoPixelW > 0 && videoPixelH > 0) {
            maybeEnterPendingSensorFullscreen()
            if (videoPixelW != prevW || videoPixelH != prevH) {
                publishPipParams("videoSize")
            }
        }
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
        if (fullscreen) {
            exitFullscreen()
            // Back may race a helper collapse; keep the watch page expanded.
            if (android.os.SystemClock.elapsedRealtime() < suppressCollapseUntilElapsed) {
                Log.i(TAG, "collapse suppressed after fullscreen exit")
                return
            }
        }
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
            suppressFullscreenUntilPortrait = false
            lockPortraitAfterFsExit = false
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
        resumeSeekAppliedForId = null
        // Cover ending-clip pause races that arrive right after this open.
        ignoreUserPauseUntilElapsed = android.os.SystemClock.elapsedRealtime() + 8_000L
        if (id != previousId) {
            currentArtist = ""
            playbackPositionSec = 0.0
            playbackDurationSec = 0.0
            playbackPositionUpdatedAtElapsed = 0L
        }
        updateMiniPlayButton()
        // Keep resume timestamps (t=/start=); drop Mix/radio playlist params.
        // Never apply local resume during queue advance — the shared player can
        // still report the previous clip's currentTime under the new id.
        val urlStart = UrlPolicy.startSeconds(url)
        val localStart = if (
            urlStart == null &&
            !id.isNullOrBlank() &&
            !preserveChrome
        ) {
            positionStore.recall(id)
        } else {
            null
        }
        if (preserveChrome && id != null && id != previousId) {
            // Block local resume / stale remember until the new clip is fresh.
            resumeSeekAppliedForId = id
        }
        val playUrl = when {
            !id.isNullOrBlank() -> UrlPolicy.watchUrl(id, urlStart ?: localStart)
            else -> url
        }
        if (!id.isNullOrBlank()) {
            // Use video id until a real title arrives — never store "YouTube".
            queueStore.ensureNowPlaying(
                QueueItem(id, titleForQueue.ifBlank { id }, playUrl),
            )
            refreshQueue()
        }
        val sameDoc = preserveChrome &&
            !id.isNullOrBlank() &&
            previousId != null &&
            previousId != id
        Log.i(
            TAG,
            "openPlayer id=$id expected=$expectedVideoId url=$playUrl " +
                "start=${urlStart ?: localStart} localResume=${localStart != null && urlStart == null} " +
                "(from=$url preserve=$preserveChrome mini=$keepMini fs=$keepFs " +
                "sameDoc=$sameDoc strategy=$STRATEGY_PLAINLINK pip=$keepPip)",
        )
        playerSession.setActive(true)
        if (sameDoc) {
            // Primary: same-document plainlink (<a href="/watch?v=ID"> click).
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "navigateWatch")
                    .put("url", playUrl)
                    .put("videoId", id)
                    .put("startSeconds", urlStart ?: localStart ?: 0)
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
            // Prefer real YouTube FS again after navigate; fall back to native fit
            // only if the helper cannot re-enter fullscreen without a gesture.
            youtubeFullscreenOk = false
            nativeVideoFit = false
            hideSystemBars()
            applyPlayerLayout()
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "enterFullscreen")
                    .put("requestYoutube", true)
                    .put("alreadyFullscreen", geckoFullscreen)
                    .put("surfaceWidth", playerView.width)
                    .put("surfaceHeight", playerView.height),
            )
            scheduleNativeFitFallback("advance")
            // Re-assert immersive chrome after YT tears down DOM FS mid-load.
            listOf(400L, 1200L, 2500L).forEach { delay ->
                playerHost.postDelayed({
                    if (!playerOpen || miniPlayer || !fullscreen) return@postDelayed
                    hideSystemBars()
                    if (!geckoFullscreen && !youtubeFullscreenOk) {
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "enterFullscreen")
                                .put("requestYoutube", true)
                                .put("alreadyFullscreen", false)
                                .put("surfaceWidth", playerView.width)
                                .put("surfaceHeight", playerView.height),
                        )
                    }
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
        // Keep the native pull-down hit target above a reloading GeckoView.
        if (!miniPlayer && !fullscreen) {
            playerDragHandle.visibility = View.VISIBLE
            playerDragHandle.bringToFront()
        }
    }

    private fun armForcePlay(reason: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        forcePlayUntilElapsed = now + 12_000L
        forcePlayArmed = true
        userPausedPlayback = false
        val gen = ++playAttemptGeneration
        Log.i(
            TAG,
            "forcePlay arm reason=$reason until=+12s gen=$gen expected=$expectedVideoId " +
                "strategy=$STRATEGY_PLAINLINK",
        )
        // Helper owns a gentle 1 Hz playVideo watchdog; native only arms it.
        sendArmPlay(12_000)
        // One delayed re-arm in case the first message raced a document reload.
        playerHost.postDelayed({
            if (gen != playAttemptGeneration) return@postDelayed
            if (userPausedPlayback || !forcePlayArmed) return@postDelayed
            resendArmPlay("delayed")
        }, 1500L)
    }

    /** Remaining forcePlay window in ms, or 0 if disarmed / expired. */
    private fun remainingForcePlayWindowMs(): Int {
        if (!forcePlayArmed) return 0
        val left = (forcePlayUntilElapsed - android.os.SystemClock.elapsedRealtime()).toInt()
        return left.coerceAtLeast(0)
    }

    private fun sendArmPlay(windowMs: Int, force: Boolean = true) {
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "armPlay")
                .put("expectedVideoId", expectedVideoId ?: "")
                .put("windowMs", windowMs.coerceAtLeast(1000))
                // Force clears a sticky ending-clip userPausedLocked in the helper.
                .put("force", force),
        )
    }

    /**
     * Re-deliver armPlay with the remaining window. Used when the helper/bridge
     * reports ready after cold-open messages were lost, and for the delayed re-arm.
     */
    private fun resendArmPlay(reason: String) {
        if (userPausedPlayback || !forcePlayArmed) return
        val left = remainingForcePlayWindowMs()
        if (left <= 0) return
        Log.i(
            TAG,
            "forcePlay resend reason=$reason windowMs=$left expected=$expectedVideoId",
        )
        sendArmPlay(left)
    }

    private fun disarmForcePlay(reason: String) {
        if (!forcePlayArmed && forcePlayUntilElapsed == 0L) return
        forcePlayArmed = false
        forcePlayUntilElapsed = 0L
        playAttemptGeneration += 1
        Log.i(TAG, "forcePlay disarm reason=$reason expected=$expectedVideoId")
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "clearArmPlay")
                .put("reason", reason)
                .put("userPaused", userPausedPlayback),
        )
    }

    private fun maybeForcePlay(reason: String) {
        if (!playerOpen) return
        if (userPausedPlayback || !forcePlayArmed) return
        Log.i(
            TAG,
            "forcePlay try reason=$reason mini=$miniPlayer fs=$fullscreen " +
                "pip=${isInPictureInPictureMode} expected=$expectedVideoId " +
                "strategy=$STRATEGY_PLAINLINK playingHint=$playing",
        )
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "play")
                .put("expectedVideoId", expectedVideoId ?: "")
                .put("reason", reason),
        )
        try {
            geckoMedia?.play()
        } catch (_: Exception) {
        }
        startPlaybackService()
    }

    private fun rememberCurrentPosition(force: Boolean = false) {
        // Positions are persisted from videoState; this is only a log breadcrumb
        // when the user pauses from the in-player / notification controls.
        if (!force) return
        Log.i(TAG, "rememberCurrentPosition id=$currentVideoId diag=$lastVideoDiag")
    }

    /**
     * Local resume backup when the watch URL had no t=/start= and YouTube left
     * the media near zero. Never overrides an in-progress YouTube resume.
     */
    private fun maybeApplyLocalResume(videoId: String, currentTime: Double, duration: Double) {
        if (resumeSeekAppliedForId == videoId) return
        // Never seek during PiP / PiP exit races — stale near-zero samples after
        // FS teardown would jump backwards to a saved position.
        if (appInPip || isInPictureInPictureMode) return
        if (android.os.SystemClock.elapsedRealtime() < suppressLocalResumeUntilElapsed) return
        // Never cross-apply while a queue advance is in flight.
        if (android.os.SystemClock.elapsedRealtime() < autoAdvancingUntilElapsed) return
        if (expectedVideoId != null && videoId != expectedVideoId) return
        if (!currentTime.isFinite() || currentTime > 3.0) {
            if (currentTime.isFinite() && currentTime > 3.0) {
                resumeSeekAppliedForId = videoId
            }
            return
        }
        val start = positionStore.recall(videoId, duration) ?: return
        if (start <= 3) return
        resumeSeekAppliedForId = videoId
        Log.i(TAG, "localResume seek id=$videoId to=${start}s (pageWas=$currentTime)")
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "seekTo")
                .put("seconds", start),
        )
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
        requestedOrientation = preferredSensorOrientation()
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
        pushUiModeFromAppState()
        applyOrientation(resources.configuration)
        if (!fullscreen && !appInPip) {
            schedulePostExitLayoutRepair("expanded")
        }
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
        suppressFullscreenUntilPortrait = false
        lockPortraitAfterFsExit = false
        appInPip = false
        pipSavedChrome = null
        layoutRepairGeneration += 1
        layoutRepairActive = false
        layoutRepairAwaitingOk = false
        layoutRepairArmedReason = ""
        requestedOrientation = preferredSensorOrientation()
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
            miniTouchShield.visibility = View.GONE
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
            miniTouchShield.visibility = View.GONE
            playerDragHandle.visibility = View.GONE
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
            params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            if (nativeVideoFit && !appInPip) {
                // Same trick as mini: keep the watch GeckoView at portrait expanded
                // size and scale/clip the video rect into the immersive host.
                // Never in PiP — surface must MATCH_PARENT the PiP window.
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
            miniTouchShield.visibility = View.VISIBLE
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
            miniTouchShield.bringToFront()
            miniChrome.bringToFront()
            bottomBar.bringToFront()
            scheduleMiniTransform()
        } else {
            // Expanded watch page. In landscape the bottom tabs steal vertical space
            // (YT paints a ~422px video into a ~281px viewport) — hide them so the
            // player fills the visible area, same as after exiting immersive FS.
            val landscapeWatch = isLandscape()
            browseView.visibility = View.GONE
            bottomBar.visibility = if (landscapeWatch) View.GONE else View.VISIBLE
            miniChrome.visibility = View.GONE
            miniTouchShield.visibility = View.GONE
            playerDragHandle.visibility = if (landscapeWatch) View.GONE else View.VISIBLE
            resetPlayerViewLayout()
            params.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.height = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            if (landscapeWatch) {
                params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
                params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            } else {
                params.bottomToTop = R.id.bottomBar
                params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            }
            playerHost.bringToFront()
            if (!landscapeWatch) {
                playerDragHandle.bringToFront()
                bottomBar.bringToFront()
            }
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
        if (!nativeVideoFit || !fullscreen || !playerOpen || appInPip) return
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
        // Cover only the video strip so mini play/close stay clickable.
        val shieldLp = (miniTouchShield.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(stripW, ViewGroup.LayoutParams.MATCH_PARENT)
        shieldLp.width = stripW
        shieldLp.height = ViewGroup.LayoutParams.MATCH_PARENT
        shieldLp.gravity = Gravity.TOP or Gravity.START
        miniTouchShield.layoutParams = shieldLp
        miniTouchShield.visibility = View.VISIBLE
        miniTouchShield.bringToFront()
        miniChrome.bringToFront()
        Log.i(
            TAG,
            "miniTransform scale=$scale strip=$stripW hostH=$hostH stable=$hasStableMiniCrop " +
                "video=${cssW}x$cssH@$cssLeft,$cssTop $lastVideoDiag",
        )
    }

    private fun applyVideoFitTransform() {
        if (!nativeVideoFit || !fullscreen || !playerOpen || miniPlayer || appInPip) return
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
        // Sensor landscape fallback: show the full video centered (contain).
        val scale = minOf(hostW / videoPxW, hostH / videoPxH)
        playerView.pivotX = 0f
        playerView.pivotY = 0f
        playerView.scaleX = scale
        playerView.scaleY = scale
        playerView.translationX = (hostW - videoPxW * scale) / 2f - leftPx * scale
        playerView.translationY = (hostH - videoPxH * scale) / 2f - topPx * scale
        Log.i(
            TAG,
            "videoFit contain scale=$scale host=${hostW}x$hostH " +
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
        ignoreUserPauseUntilElapsed = now + 12_000L
        expectedVideoId = next.videoId
        currentTitle = next.title
        userPausedPlayback = false
        // End-arm consumed by this advance; successor starts clean.
        endReachedForVideoId = null
        Log.i(
            TAG,
            "autoAdvance reason=$reason next=${next.videoId} " +
                "mini=$miniPlayer fs=$fullscreen pip=$appInPip " +
                "remaining=${queueStore.snapshot().size}",
        )
        // Keep mini / immersive / PiP chrome; queue advance must not bounce UI.
        openPlayer(next.url, preserveChrome = true)
        maybeForcePlay("advanceImmediate")
    }

    fun playFromNotification() {
        // Explicit user resume from the system media card / mini controls.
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
                .put("reason", "notification")
                .put("force", true),
        )
        startPlaybackService(force = true)
        scheduleMediaPositionTicker()
    }

    fun pauseFromNotification() {
        userPausedPlayback = true
        disarmForcePlay("notificationPause")
        // Freeze the extrapolated clock at the pause instant.
        notePlaybackPosition(estimatedPlaybackPositionSec())
        playing = false
        updateMiniPlayButton()
        geckoMedia?.pause()
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "pause")
                .put("reason", "notification")
                .put("userPaused", true),
        )
        startPlaybackService(force = true)
    }

    fun seekFromNotification(seconds: Double) {
        if (!playerOpen) return
        val target = seconds.coerceAtLeast(0.0)
        notePlaybackPosition(target)
        Log.i(TAG, "seekFromNotification to=${target}s id=$currentVideoId")
        val id = currentVideoId
        if (id != null && target < 3.0) {
            positionStore.clear(id)
            resumeSeekAppliedForId = id
        } else if (id != null) {
            positionStore.remember(id, target, playbackDurationSec)
        }
        try {
            geckoMedia?.seekTo(target, true)
        } catch (error: Exception) {
            Log.w(TAG, "gecko seekTo failed: ${error.message}")
        }
        // Notification scrub is intentional — allow even while PiP blocks helper seeks.
        if (!appInPip && !isInPictureInPictureMode) {
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "seekTo")
                    .put("seconds", target),
            )
        }
        startPlaybackService(force = true, userSeek = true)
    }

    /**
     * Media-session previous: restart current video when mid-play. The queue
     * does not keep history, so there is no prior item to restore.
     */
    fun seekOrPreviousFromNotification(positionMs: Long) {
        if (!playerOpen) return
        if (positionMs > 3_000L || playbackPositionSec > 3.0) {
            seekFromNotification(0.0)
            return
        }
        Log.i(TAG, "seekOrPrevious ignored (already near start) posMs=$positionMs")
    }

    private fun notePlaybackPosition(positionSec: Double) {
        if (!positionSec.isFinite() || positionSec < 0) return
        // Brief pause/resume in PiP can report an older currentTime; never rewind
        // the media-session clock from those stale samples.
        val inPip = appInPip || (::playerView.isInitialized && isInPictureInPictureMode)
        if (
            inPip &&
            playbackPositionSec.isFinite() &&
            positionSec + 0.75 < playbackPositionSec
        ) {
            Log.i(
                TAG,
                "skip rewind position in PiP from=${(playbackPositionSec * 1000).toLong()} " +
                    "to=${(positionSec * 1000).toLong()}",
            )
            return
        }
        playbackPositionSec = positionSec
        playbackPositionUpdatedAtElapsed = android.os.SystemClock.elapsedRealtime()
    }

    /**
     * Live position for the media session. While playing, extrapolate from the
     * last known sample so republishes (debug hook, metadata-only updates) do
     * not rewind the scrubber.
     */
    private fun estimatedPlaybackPositionSec(): Double {
        var pos = playbackPositionSec
        if (
            playing &&
            !userPausedPlayback &&
            playbackPositionUpdatedAtElapsed > 0L &&
            pos.isFinite()
        ) {
            val deltaMs =
                android.os.SystemClock.elapsedRealtime() - playbackPositionUpdatedAtElapsed
            if (deltaMs > 0L) {
                pos += deltaMs / 1000.0
            }
        }
        if (playbackDurationSec.isFinite() && playbackDurationSec > 0) {
            pos = pos.coerceIn(0.0, playbackDurationSec)
        } else if (pos < 0) {
            pos = 0.0
        }
        return pos
    }

    private fun scheduleMediaPositionTicker() {
        if (!::playerHost.isInitialized) return
        if (!playerOpen || !playing || userPausedPlayback) return
        if (mediaPositionTickerPosted) return
        mediaPositionTickerPosted = true
        playerHost.postDelayed(mediaPositionTicker, 1000L)
    }

    private fun startPlaybackService(
        throttle: Boolean = false,
        force: Boolean = false,
        userSeek: Boolean = false,
    ) {
        if (!playerOpen && !force) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (throttle && !force && now - lastMediaNotifyElapsed < 900L) return
        lastMediaNotifyElapsed = now
        maybeRequestNotificationPermissionForPlayback()
        val hasNext = queueStore.snapshot().size > 1
        val livePos = estimatedPlaybackPositionSec()
        val intent = Intent(this, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_UPDATE)
            .putExtra(
                PlaybackService.EXTRA_TITLE,
                currentTitle.ifBlank { getString(R.string.notification_playing) },
            )
            .putExtra(PlaybackService.EXTRA_ARTIST, currentArtist)
            .putExtra(PlaybackService.EXTRA_VIDEO_ID, currentVideoId.orEmpty())
            .putExtra(PlaybackService.EXTRA_PLAYING, playing && !userPausedPlayback)
            .putExtra(
                PlaybackService.EXTRA_POSITION_MS,
                (livePos * 1000.0).toLong().coerceAtLeast(0L),
            )
            .putExtra(
                PlaybackService.EXTRA_DURATION_MS,
                (playbackDurationSec * 1000.0).toLong().coerceAtLeast(0L),
            )
            .putExtra(PlaybackService.EXTRA_HAS_NEXT, hasNext)
            .putExtra(PlaybackService.EXTRA_USER_SEEK, userSeek)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (error: Exception) {
            Log.e(TAG, "startPlaybackService failed: ${error.message}", error)
        }
        if (playing && !userPausedPlayback) scheduleMediaPositionTicker()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val alreadyPip = isInPictureInPictureMode
        Log.i(
            TAG,
            "onUserLeaveHint autoPip=${prefs.autoPipOnHome} playerOpen=$playerOpen " +
                "playing=$playing alreadyPip=$alreadyPip appInPip=$appInPip",
        )
        if (
            prefs.autoPipOnHome &&
            playerOpen &&
            playing &&
            !alreadyPip
        ) {
            enterPip()
        } else if (alreadyPip) {
            // setAutoEnterEnabled often wins the race before this hint runs.
            Log.i(TAG, "pipEnter path=autoEnterEnabled (already in PiP at leave-hint)")
            lastPipEnterPath = "autoEnterEnabled"
            // Latch early so position/seek guards apply before chrome reset.
            appInPip = true
            userPausedPlayback = false
            ignoreUserPauseUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 4_000L
            suppressLocalResumeUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 5_000L
        }
    }

    private fun pipAspectRatio(): Rational {
        val w = when {
            videoPixelW > 0 && videoPixelH > 0 -> videoPixelW
            videoCssW > 1f && videoCssH > 1f -> videoCssW.toInt().coerceAtLeast(1)
            else -> 16
        }
        val h = when {
            videoPixelW > 0 && videoPixelH > 0 -> videoPixelH
            videoCssW > 1f && videoCssH > 1f -> videoCssH.toInt().coerceAtLeast(1)
            else -> 9
        }
        // Android PiP rejects aspects outside ~1:2.39 .. 2.39:1.
        val aspect = w.toDouble() / h.toDouble()
        return when {
            aspect > 2.39 -> Rational(239, 100)
            aspect < 100.0 / 239.0 -> Rational(100, 239)
            else -> Rational(w, h)
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(pipAspectRatio())
        val hint = Rect()
        if (::playerView.isInitialized &&
            playerView.getGlobalVisibleRect(hint) &&
            hint.width() >= 2 &&
            hint.height() >= 2
        ) {
            builder.setSourceRectHint(hint)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            // System can auto-enter on Home when params are published ahead of time.
            val auto =
                prefs.autoPipOnHome &&
                    playerOpen &&
                    playing &&
                    !userPausedPlayback &&
                    !miniPlayer
            builder.setAutoEnterEnabled(auto)
        }
        return builder.build()
    }

    /** Publish aspect / sourceRectHint / auto-enter whenever playback is ready. */
    private fun publishPipParams(reason: String) {
        if (Build.VERSION.SDK_INT < 26) return
        if (!playerOpen) return
        try {
            setPictureInPictureParams(buildPipParams())
            Log.i(
                TAG,
                "pipParams reason=$reason aspect=${pipAspectRatio()} " +
                    "pv=${playerView.width}x${playerView.height} " +
                    "pip=${isInPictureInPictureMode}",
            )
        } catch (e: Exception) {
            Log.w(TAG, "pipParams failed: ${e.message}")
        }
    }

    private fun showPipCoverOverlay() {
        if (!::pipCover.isInitialized) return
        pipCover.visibility = View.VISIBLE
        pipCover.bringToFront()
    }

    private fun hidePipCoverOverlay() {
        if (!::pipCover.isInitialized) return
        pipCover.visibility = View.GONE
    }

    /**
     * Must call [enterPictureInPictureMode] synchronously from [onUserLeaveHint].
     * Deferred posts run after pause/stop and the system refuses PiP.
     * Page prep / fill runs from onPictureInPictureModeChanged after a size change.
     * On API 31+, [setAutoEnterEnabled] may already have entered — log that path.
     */
    private fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) return
        if (isInPictureInPictureMode) {
            Log.i(TAG, "pipEnter path=skippedAlreadyInPip")
            lastPipEnterPath = "autoEnterEnabled"
            return
        }
        cancelPendingFullscreenWork("enterPip")
        pendingSensorFullscreen = false
        // Latch early so mediaSession / helper pauses between leave-hint and
        // onPictureInPictureModeChanged do not sticky-stop playback.
        appInPip = true
        userPausedPlayback = false
        lastPlayerUserTouchElapsed = 0L
        ignoreUserPauseUntilElapsed =
            android.os.SystemClock.elapsedRealtime() + 4_000L
        if (pipSavedChrome == null) pipSavedChrome = capturePipChrome()
        captureFitBaseFromPlayerView()
        showPipCoverOverlay()
        publishPipParams("enterPip")
        pipManualEnterAttempted = true
        val entered = try {
            enterPictureInPictureMode(buildPipParams())
        } catch (e: Exception) {
            Log.w(TAG, "enterPictureInPictureMode failed: ${e.message}")
            false
        }
        lastPipEnterPath =
            if (entered) "enterPictureInPictureMode" else "enterPictureInPictureMode-refused"
        Log.i(TAG, "pipEnter path=$lastPipEnterPath returned=$entered")
        if (!entered) {
            pipManualEnterAttempted = false
            appInPip = false
            hidePipCoverOverlay()
            sendHelper(
                playerSession,
                JSONObject().put("type", "clearPipChrome").put("reason", "pipEnterRefused"),
            )
        }
    }

    /**
     * Deterministic chrome reset: identity view transforms, MATCH_PARENT,
     * clear fitBase / nativeFit, and tell the helper to drop every mode-* class
     * + YT FS. One call site for PiP enter/exit, rotation, and Back-from-FS.
     */
    private fun resetPlaybackChrome(
        reason: String,
        targetMode: String,
        clearYoutubeOk: Boolean = targetMode != "fullscreen",
    ) {
        cancelNativeVideoFit()
        resetPlayerViewLayout()
        // Drop poisoned landscape/portrait fit bases; re-seed after size settle.
        // Keep fitBase when entering fullscreen so native-fit fallback can map.
        if (targetMode != "fullscreen") {
            fitBaseW = 0
            fitBaseH = 0
        }
        if (geckoFullscreen && targetMode != "fullscreen") {
            ignoreGeckoFsExitUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 2_000L
            clearGeckoFullscreen()
        }
        if (clearYoutubeOk) youtubeFullscreenOk = false
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "resetPlaybackChrome")
                .put("reason", reason)
                .put("targetMode", targetMode),
        )
        Log.i(
            TAG,
            "resetPlaybackChrome reason=$reason target=$targetMode " +
                "clearYtOk=$clearYoutubeOk " +
                "pv=${playerView.width}x${playerView.height} " +
                "scale=${playerView.scaleX} tx=${playerView.translationX}",
        )
    }

    /**
     * Arm exactly one layout action when [playerView] size actually changes.
     * Replaces fixed-delay postDelayed layout churn.
     */
    private fun armLayoutOnSizeChange(
        reason: String,
        requireChange: Boolean = true,
        onSize: (w: Int, h: Int) -> Unit,
    ) {
        clearSizeLayoutArm()
        val gen = ++sizeLayoutGeneration
        val baselineW = playerView.width
        val baselineH = playerView.height
        lastSizeLayoutW = baselineW
        lastSizeLayoutH = baselineH
        var fired = false
        fun fire(w: Int, h: Int, how: String) {
            if (fired || gen != sizeLayoutGeneration) return
            fired = true
            clearSizeLayoutArm()
            lastSizeLayoutW = w
            lastSizeLayoutH = h
            Log.i(TAG, "sizeLayout fire how=$how reason=$reason pv=${w}x$h")
            onSize(w, h)
        }
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (gen != sizeLayoutGeneration) return@OnLayoutChangeListener
            val w = playerView.width
            val h = playerView.height
            if (w < 2 || h < 2) return@OnLayoutChangeListener
            if (requireChange && w == baselineW && h == baselineH) return@OnLayoutChangeListener
            fire(w, h, "onLayoutChange")
        }
        sizeLayoutListener = listener
        playerView.addOnLayoutChangeListener(listener)
        Log.i(
            TAG,
            "sizeLayout arm reason=$reason requireChange=$requireChange " +
                "pv=${baselineW}x$baselineH",
        )
        if (!requireChange && baselineW >= 2 && baselineH >= 2) {
            playerView.post {
                if (gen != sizeLayoutGeneration) return@post
                fire(playerView.width, playerView.height, "immediate")
            }
        } else {
            playerView.requestLayout()
            playerHost.requestLayout()
            // Landscape FS→PiP: size often lands one frame later without a
            // distinct onLayoutChange from our baseline if we armed too late.
            playerView.post {
                if (gen != sizeLayoutGeneration || fired) return@post
                val w = playerView.width
                val h = playerView.height
                if (w < 2 || h < 2) return@post
                if (requireChange && w == baselineW && h == baselineH) return@post
                fire(w, h, "post")
            }
        }
    }

    private fun clearSizeLayoutArm() {
        sizeLayoutListener?.let { listener ->
            if (::playerView.isInitialized) {
                playerView.removeOnLayoutChangeListener(listener)
            }
        }
        sizeLayoutListener = null
    }

    /** Combined native + page geometry for PiP crop debugging. */
    private fun logPipGeometry(reason: String) {
        Log.i(
            TAG,
            "pipGeometry reason=$reason path=$lastPipEnterPath " +
                "pv=${playerView.width}x${playerView.height} " +
                "host=${playerHost.width}x${playerHost.height} " +
                "scale=${playerView.scaleX},${playerView.scaleY} " +
                "tx=${playerView.translationX},${playerView.translationY} " +
                "pivot=${playerView.pivotX},${playerView.pivotY} " +
                "fitBase=${fitBaseW}x$fitBaseH nativeFit=$nativeVideoFit " +
                "lp=${playerView.layoutParams?.width}x${playerView.layoutParams?.height}",
        )
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "dumpPlayerLayout")
                .put("reason", reason)
                .put("surfaceWidth", playerView.width)
                .put("surfaceHeight", playerView.height),
        )
    }

    private fun applyPipLayoutForSurface(
        w: Int,
        h: Int,
        reason: String,
        scheduleStable: Boolean = true,
    ) {
        if (!appInPip && !isInPictureInPictureMode) return
        // If GeckoDisplay still has the pre-PiP surface size, force that first.
        // (CSS-viewport recovery is separate — surfaceBounds often already match.)
        if (!reason.startsWith("after-force:") &&
            !reason.startsWith("after-css-fix:") &&
            !reason.startsWith("reattach:") &&
            !pipCompositorMatchesView()
        ) {
            if (forcePipGeckoCompositorSize("pre-fill:$reason")) {
                return
            }
        }
        lastPipFillW = w
        lastPipFillH = h
        resetPlayerViewLayout()
        applyPlayerLayout()
        publishPipParams("pipSize:$reason")
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "pipSurfaceReady")
                .put("reason", reason)
                .put("surfaceWidth", w)
                .put("surfaceHeight", h),
        )
        logPipGeometry("pipSize:$reason")
        if (scheduleStable) schedulePipFillStableRecheck()
    }

    private fun pipSurfaceBounds(): Rect {
        val bounds = Rect()
        if (!::playerSession.isInitialized) return bounds
        try {
            playerSession.getSurfaceBounds(bounds)
        } catch (_: Exception) {
        }
        return bounds
    }

    private fun pipSurfaceBoundsLog(): String {
        val b = pipSurfaceBounds()
        return "${b.width()}x${b.height()}"
    }

    /** True when Gecko's last surfaceChanged size matches the live GeckoView. */
    private fun pipCompositorMatchesView(): Boolean {
        if (!::playerView.isInitialized) return true
        val b = pipSurfaceBounds()
        return VideoSizeCheckPolicy.surfaceBoundsMatchView(
            surfaceWidth = b.width(),
            surfaceHeight = b.height(),
            viewWidth = playerView.width,
            viewHeight = playerView.height,
        )
    }

    /**
     * Only when getSurfaceBounds disagrees with the View. bd6d349 showed most
     * failures already have matching surfaceBounds — those need CSS recovery.
     */
    private fun forcePipGeckoCompositorSize(reason: String): Boolean {
        if (!appInPip && !isInPictureInPictureMode) return false
        if (!::playerView.isInitialized || !::playerSession.isInitialized) return false
        val w = playerView.width
        val h = playerView.height
        if (w < 2 || h < 2) return false
        if (pipCompositorMatchesView()) return false
        if (pipCompositorForceRetries >= 3) {
            Log.w(
                TAG,
                "pip force compositor exhausted reason=$reason " +
                    "pv=${w}x$h surfaceBounds=${pipSurfaceBoundsLog()}",
            )
            return false
        }
        pipCompositorForceRetries += 1
        showPipCoverOverlay()
        Log.i(
            TAG,
            "pip force compositor reason=$reason n=$pipCompositorForceRetries " +
                "pv=${w}x$h surfaceBounds=${pipSurfaceBoundsLog()}",
        )
        try {
            playerSession.setActive(true)
        } catch (_: Exception) {
        }
        applyCssViewportMechanism("requestNewSurface")
        pipAfterForceFill?.let { playerHost.removeCallbacks(it) }
        val gen = pipFillGeneration
        val run = Runnable {
            if (gen != pipFillGeneration || !appInPip) return@Runnable
            try {
                playerSession.setActive(true)
            } catch (_: Exception) {
            }
            val nw = playerView.width
            val nh = playerView.height
            Log.i(
                TAG,
                "pip after force fill reason=$reason pv=${nw}x$nh " +
                    "surfaceBounds=${pipSurfaceBoundsLog()} match=${pipCompositorMatchesView()}",
            )
            if (nw >= 2 && nh >= 2) {
                applyPipLayoutForSurface(nw, nh, "after-force:$reason")
            }
            try {
                geckoMedia?.play()
            } catch (_: Exception) {
            }
        }
        pipAfterForceFill = run
        playerHost.postDelayed(run, 220L)
        return true
    }

    private fun notePipCssViewportStale(reason: String) {
        if (!appInPip) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (cssViewportStaleSinceElapsed <= 0L) {
            cssViewportStaleSinceElapsed = now
            Log.i(TAG, "pip css viewport stale armed reason=$reason")
        }
        if (cssViewportFixStep >= 0) return
        val waited = now - cssViewportStaleSinceElapsed
        if (waited < 500L) {
            cssViewportFixArm?.let { playerHost.removeCallbacks(it) }
            val gen = cssViewportFixGen
            val run = Runnable {
                if (gen != cssViewportFixGen || !appInPip) return@Runnable
                if (cssViewportFixStep >= 0) return@Runnable
                startCssViewportFix(reason)
            }
            cssViewportFixArm = run
            playerHost.postDelayed(run, 500L - waited)
            return
        }
        startCssViewportFix(reason)
    }

    private fun startCssViewportFix(reason: String) {
        if (!appInPip && !isInPictureInPictureMode) return
        if (cssViewportFixStep >= 0) return
        cssViewportFixGen += 1
        cssViewportFixStep = 0
        cssViewportFixReason = reason
        showPipCoverOverlay()
        Log.i(
            TAG,
            "pip css viewport fix start reason=$reason gen=$cssViewportFixGen " +
                "pv=${playerView.width}x${playerView.height} " +
                "surfaceBounds=${pipSurfaceBoundsLog()}",
        )
        runCssViewportFixStep()
    }

    private fun advanceCssViewportFix(reason: String) {
        if (cssViewportFixStep < 0) {
            notePipCssViewportStale(reason)
            return
        }
        val next = cssViewportFixStep + 1
        if (next >= cssViewportFixMechanisms.size) {
            Log.w(
                TAG,
                "pip css viewport fix exhausted reason=$reason " +
                    "tried=${cssViewportFixMechanisms.joinToString()}",
            )
            clearCssViewportFixState(success = false)
            val w = playerView.width
            val h = playerView.height
            if (w >= 2 && h >= 2) {
                applyPipLayoutForSurface(w, h, "css-fix-exhausted")
            }
            return
        }
        cssViewportFixStep = next
        Log.i(TAG, "pip css viewport fix advance reason=$reason step=$next")
        runCssViewportFixStep()
    }

    private fun runCssViewportFixStep() {
        if (!::playerView.isInitialized || !::playerSession.isInitialized) return
        if (!appInPip && !isInPictureInPictureMode) return
        val step = cssViewportFixStep
        if (step < 0 || step >= cssViewportFixMechanisms.size) return
        val mechanism = cssViewportFixMechanisms[step]
        val gen = cssViewportFixGen
        Log.i(
            TAG,
            "pip css viewport fix try mechanism=$mechanism step=$step " +
                "reason=$cssViewportFixReason " +
                "pv=${playerView.width}x${playerView.height} " +
                "surfaceBounds=${pipSurfaceBoundsLog()}",
        )
        applyCssViewportMechanism(mechanism)
        cssViewportFixVerify?.let { playerHost.removeCallbacks(it) }
        val run = Runnable {
            if (gen != cssViewportFixGen) return@Runnable
            if (!appInPip && !isInPictureInPictureMode) return@Runnable
            val w = playerView.width
            val h = playerView.height
            // Refill after the nudge, then ask the page if innerWidth moved.
            if (w >= 2 && h >= 2) {
                applyPipLayoutForSurface(
                    w,
                    h,
                    "after-css-fix:$mechanism",
                    scheduleStable = false,
                )
            }
            try {
                geckoMedia?.play()
            } catch (_: Exception) {
            }
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "checkVideoSize")
                    .put("reason", "cssViewportFix#$step:$mechanism")
                    .put("surfaceWidth", w)
                    .put("surfaceHeight", h),
            )
        }
        cssViewportFixVerify = run
        playerHost.postDelayed(run, 350L)
    }

    /**
     * Public GeckoView 162 / View nudges that can force CSS viewport recompute
     * when surfaceBounds already match. Prefer non-deactivating steps first.
     */
    private fun applyCssViewportMechanism(mechanism: String) {
        if (!::playerView.isInitialized || !::playerSession.isInitialized) return
        try {
            playerSession.setActive(true)
        } catch (_: Exception) {
        }
        when (mechanism) {
            "view-size-nudge" -> nudgePlayerViewSizeForCssViewport()
            "vertical-clipping" -> {
                try {
                    playerView.setVerticalClipping(1)
                    playerHost.post {
                        if (::playerView.isInitialized) playerView.setVerticalClipping(0)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "setVerticalClipping: ${e.message}")
                }
            }
            "dynamic-toolbar" -> {
                try {
                    playerView.setDynamicToolbarMaxHeight(1)
                    playerHost.post {
                        if (::playerView.isInitialized) {
                            playerView.setDynamicToolbarMaxHeight(0)
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "setDynamicToolbarMaxHeight: ${e.message}")
                }
            }
            "requestNewSurface" -> {
                try {
                    playerView.requestNewSurface()
                } catch (e: Exception) {
                    Log.w(TAG, "requestNewSurface: ${e.message}")
                    reattachPipPlayerSurface("requestNewSurface-fallback")
                }
            }
            "setFocused-toggle" -> {
                try {
                    playerSession.setFocused(false)
                    playerHost.post {
                        try {
                            playerSession.setFocused(true)
                        } catch (_: Exception) {
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "setFocused toggle: ${e.message}")
                }
            }
            "setActive-toggle" -> {
                try {
                    // Brief inactive can refresh screen metrics; restore ASAP.
                    playerSession.setActive(false)
                    playerHost.post {
                        try {
                            playerSession.setActive(true)
                            geckoMedia?.play()
                        } catch (_: Exception) {
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "setActive toggle: ${e.message}")
                }
            }
            "reattach" -> reattachPipPlayerSurface("css-viewport")
            else -> Log.w(TAG, "unknown css viewport mechanism=$mechanism")
        }
    }

    /** Force TextureView sizeChanged by a 1px layout pulse, then restore. */
    private fun nudgePlayerViewSizeForCssViewport() {
        if (!::playerView.isInitialized) return
        val w = playerView.width
        val h = playerView.height
        if (w < 3 || h < 2) return
        val lp = playerView.layoutParams as? FrameLayout.LayoutParams ?: return
        val prevW = lp.width
        val prevH = lp.height
        lp.width = w - 1
        lp.height = h
        playerView.layoutParams = lp
        playerView.requestLayout()
        Log.i(TAG, "view-size-nudge to ${w - 1}x$h (was lp=${prevW}x$prevH)")
        playerHost.post {
            if (!::playerView.isInitialized) return@post
            val restore = playerView.layoutParams as? FrameLayout.LayoutParams ?: return@post
            restore.width = prevW
            restore.height = prevH
            playerView.layoutParams = restore
            playerView.requestLayout()
            try {
                playerSession.setActive(true)
            } catch (_: Exception) {
            }
        }
    }

    private fun clearCssViewportFixState(success: Boolean) {
        cssViewportFixArm?.let {
            if (::playerHost.isInitialized) playerHost.removeCallbacks(it)
        }
        cssViewportFixArm = null
        cssViewportFixVerify?.let {
            if (::playerHost.isInitialized) playerHost.removeCallbacks(it)
        }
        cssViewportFixVerify = null
        if (success || cssViewportFixStep >= 0) {
            cssViewportFixGen += 1
        }
        cssViewportFixStep = -1
        cssViewportFixReason = ""
        if (success) {
            cssViewportStaleSinceElapsed = 0L
            pipGeckoMismatchRetries = 0
        }
    }

    /** Fallback when requestNewSurface is unavailable: rebind display only. */
    private fun reattachPipPlayerSurface(reason: String) {
        if (!::playerView.isInitialized || !::playerSession.isInitialized) return
        try {
            playerSession.setActive(true)
            if (playerView.session == playerSession) {
                playerView.releaseSession()
            }
            playerView.setSession(playerSession)
            playerView.invalidate()
            playerView.requestLayout()
            Log.i(TAG, "pip reattach surface reason=$reason")
        } catch (e: Exception) {
            Log.w(TAG, "pip reattach surface failed: ${e.message}")
            try {
                playerView.setSession(playerSession)
            } catch (e2: Exception) {
                Log.w(TAG, "pip reattach retry: ${e2.message}")
            }
        }
    }

    /**
     * While in PiP, GeckoView can land on the final PiP size in more than one
     * step after landscape FS (2400×1080). The one-shot [armLayoutOnSizeChange]
     * only fills the first change; refill every later GeckoView size.
     */
    private fun startPipGeckoSizeTracking() {
        stopPipGeckoSizeTracking()
        lastPipGeckoW = playerView.width
        lastPipGeckoH = playerView.height
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!appInPip) return@OnLayoutChangeListener
            val w = playerView.width
            val h = playerView.height
            if (w < 2 || h < 2) return@OnLayoutChangeListener
            if (w == lastPipGeckoW && h == lastPipGeckoH) return@OnLayoutChangeListener
            lastPipGeckoW = w
            lastPipGeckoH = h
            Log.i(
                TAG,
                "pip gecko size change pv=${w}x$h lastFill=${lastPipFillW}x$lastPipFillH " +
                    "surfaceBounds=${pipSurfaceBoundsLog()}",
            )
            pipGeckoMismatchRetries = 0
            // New View size may still need a compositor surfaceChanged.
            if (!pipCompositorMatchesView()) {
                pipCompositorForceRetries = 0
                if (forcePipGeckoCompositorSize("pip-gecko-size")) return@OnLayoutChangeListener
            }
            if (w != lastPipFillW || h != lastPipFillH) {
                applyPipLayoutForSurface(w, h, "pip-gecko-size")
            } else {
                schedulePipFillStableRecheck()
            }
        }
        pipGeckoSizeListener = listener
        playerView.addOnLayoutChangeListener(listener)
        schedulePipFillStableRecheck()
    }

    private fun schedulePipFillStableRecheck() {
        if (!::playerHost.isInitialized) return
        pipFillStableRecheck?.let { playerHost.removeCallbacks(it) }
        val gen = ++pipFillGeneration
        val run = Runnable {
            if (gen != pipFillGeneration) return@Runnable
            if (!appInPip) return@Runnable
            val w = playerView.width
            val h = playerView.height
            if (w < 2 || h < 2) return@Runnable
            Log.i(
                TAG,
                "pip fill stable recheck pv=${w}x$h surfaceBounds=${pipSurfaceBoundsLog()} " +
                    "compositorMatch=${pipCompositorMatchesView()} " +
                    "cssFixStep=$cssViewportFixStep",
            )
            if (!pipCompositorMatchesView()) {
                forcePipGeckoCompositorSize("pip-stable-1s")
            }
            // Always verify CSS viewport; arm recovery if still stale.
            applyPipLayoutForSurface(w, h, "pip-stable-1s", scheduleStable = false)
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "checkVideoSize")
                    .put("reason", "pip-stable-1s")
                    .put("surfaceWidth", w)
                    .put("surfaceHeight", h),
            )
            if (cssViewportStaleSinceElapsed > 0L || cssViewportFixStep >= 0) {
                notePipCssViewportStale("pip-stable-1s")
            }
        }
        pipFillStableRecheck = run
        playerHost.postDelayed(run, 1_000L)
    }

    private fun stopPipGeckoSizeTracking() {
        pipFillGeneration += 1
        pipFillStableRecheck?.let { runnable ->
            if (::playerHost.isInitialized) playerHost.removeCallbacks(runnable)
        }
        pipFillStableRecheck = null
        pipAfterForceFill?.let { runnable ->
            if (::playerHost.isInitialized) playerHost.removeCallbacks(runnable)
        }
        pipAfterForceFill = null
        clearCssViewportFixState(success = false)
        cssViewportStaleSinceElapsed = 0L
        pipGeckoSizeListener?.let { listener ->
            if (::playerView.isInitialized) {
                playerView.removeOnLayoutChangeListener(listener)
            }
        }
        pipGeckoSizeListener = null
        lastPipGeckoW = -1
        lastPipGeckoH = -1
        lastPipFillW = -1
        lastPipFillH = -1
        pipGeckoMismatchRetries = 0
        pipCompositorForceRetries = 0
    }

    /** CSS viewport vs live GeckoView size — CSS ok=true can still hide a bad capture. */
    private fun cssViewportMatchesPlayerView(json: JSONObject): Boolean {
        if (!::playerView.isInitialized) return true
        val dpr = json.optDouble("devicePixelRatio", 0.0).let { reported ->
            if (reported > 0.5) reported else resources.displayMetrics.density.toDouble()
        }
        return VideoSizeCheckPolicy.cssViewportMatchesGecko(
            innerWidth = json.optDouble("innerWidth", 0.0),
            innerHeight = json.optDouble("innerHeight", 0.0),
            geckoWidthPx = playerView.width,
            geckoHeightPx = playerView.height,
            devicePixelRatio = dpr,
            visualViewportW = json.optDouble("visualViewportW", 0.0),
            visualViewportH = json.optDouble("visualViewportH", 0.0),
        )
    }

    /**
     * After rotation into landscape FS, the video rect must fill the viewport
     * height (cold-start failures left a dark band / bottom crop while dumps
     * still said fit).
     */
    private fun fullscreenVideoFillsViewport(json: JSONObject): Boolean {
        val video = json.optJSONObject("videoRect") ?: return true
        val vh = video.optDouble("height", 0.0)
        val vt = video.optDouble("top", 0.0)
        if (vh < 2.0) return false
        if (vt < -8.0) return false
        val innerH = json.optDouble("innerHeight", 0.0)
        if (innerH >= 80.0 && vh < innerH * 0.85) return false
        val player = json.optJSONObject("playerRect")
        val ph = player?.optDouble("height", 0.0) ?: 0.0
        if (ph >= 80.0 && vh < ph * 0.85) return false
        return true
    }

    /**
     * Cold-start / first landscape rotation: CSS viewport can lag the View the
     * same way PiP does. Nudge once, then reattach; re-send YT FS enter after.
     */
    private fun recoverFullscreenCssViewport(reason: String, resendEnter: Boolean) {
        if (appInPip || !fullscreen || youtubeFullscreenOk) return
        if (!::playerView.isInitialized) return
        fsCssViewportPendingEnter?.let { playerHost.removeCallbacks(it) }
        val mechanism = if (fsCssViewportRecoveries == 0) "view-size-nudge" else "reattach"
        fsCssViewportRecoveries += 1
        Log.i(
            TAG,
            "fs css viewport recover reason=$reason mechanism=$mechanism " +
                "n=$fsCssViewportRecoveries pv=${playerView.width}x${playerView.height}",
        )
        applyCssViewportMechanism(mechanism)
        if (!resendEnter) return
        if (fsCssViewportRecoveries > 2) {
            Log.w(TAG, "fs css viewport recover budget exhausted reason=$reason")
            return
        }
        val gen = fullscreenAttemptGeneration
        val run = Runnable {
            if (gen != fullscreenAttemptGeneration) return@Runnable
            if (!fullscreen || youtubeFullscreenOk || appInPip) return@Runnable
            scheduleYoutubeFullscreenEnter(
                reason = "after-css-recover:$reason",
                tryYoutube = true,
                gen = gen,
                resetBudget = true,
            )
        }
        fsCssViewportPendingEnter = run
        playerHost.postDelayed(run, 400L)
    }

    /** Bump generation so delayed FS helpers cannot fire in PiP / after cancel. */
    private fun cancelPendingFullscreenWork(reason: String) {
        fullscreenAttemptGeneration += 1
        pendingPortraitExit?.let { playerHost.removeCallbacks(it) }
        pendingPortraitExit = null
        Log.i(TAG, "cancelPendingFullscreenWork reason=$reason gen=$fullscreenAttemptGeneration")
    }

    private fun canRunFullscreenHelpers(): Boolean {
        if (effectivelyInPip()) return false
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        if (!playerOpen || miniPlayer) return false
        return true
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

    private fun capturePipChrome(): PipSavedChrome {
        val pvLp = playerView.layoutParams as? FrameLayout.LayoutParams
        return PipSavedChrome(
            nativeVideoFit = nativeVideoFit,
            youtubeFullscreenOk = youtubeFullscreenOk,
            fullscreen = fullscreen,
            fitBaseW = fitBaseW,
            fitBaseH = fitBaseH,
            expandedPlayerW = expandedPlayerW,
            expandedPlayerH = expandedPlayerH,
            playerViewW = pvLp?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
            playerViewH = pvLp?.height ?: ViewGroup.LayoutParams.MATCH_PARENT,
            scaleX = playerView.scaleX,
            scaleY = playerView.scaleY,
            translationX = playerView.translationX,
            translationY = playerView.translationY,
            pivotX = playerView.pivotX,
            pivotY = playerView.pivotY,
        )
    }

    /** Drop PiP cover scale/translation and unlock MATCH_PARENT on the GeckoView. */
    private fun resetPipAppliedViewChrome() {
        cancelNativeVideoFit()
        resetPlayerViewLayout()
    }

    /**
     * Undo every GeckoView transform PiP applied, then restore the exact pre-PiP
     * fitBase / expanded sizes. Never restore nativeVideoFit — that re-locks a
     * portrait fitBase into landscape and sticks fallback across rotations.
     */
    private fun restorePipChromeBeforeLayout(saved: PipSavedChrome?) {
        resetPipAppliedViewChrome()
        if (saved != null) {
            fitBaseW = saved.fitBaseW
            fitBaseH = saved.fitBaseH
            expandedPlayerW = saved.expandedPlayerW
            expandedPlayerH = saved.expandedPlayerH
            nativeVideoFit = false
            pipSavedChrome = null
        }
    }

    private fun waitForStableLandscapeLayout(layoutGen: Int, onReady: () -> Unit) {
        val periodMs = 50L
        val needStableMs = 300L
        val attempt = object : Runnable {
            var tries = 0
            var lastW = 0
            var lastH = 0
            var stableMs = 0L
            override fun run() {
                if (layoutGen != pipExitLayoutGeneration) return
                if (appInPip || !playerOpen) return
                val w = playerView.width
                val h = playerView.height
                if (w > h && w > 0 && h > 0) {
                    if (w == lastW && h == lastH) {
                        stableMs += periodMs
                        if (stableMs >= needStableMs) {
                            Log.i(TAG, "pipExit land stable pv=${w}x$h tries=$tries")
                            onReady()
                            return
                        }
                    } else {
                        stableMs = 0L
                        lastW = w
                        lastH = h
                    }
                } else {
                    stableMs = 0L
                    lastW = 0
                    lastH = 0
                }
                if (tries++ < 40) {
                    playerHost.postDelayed(this, periodMs)
                } else {
                    Log.w(TAG, "pipExit land stable timeout pv=${w}x$h — continue")
                    onReady()
                }
            }
        }
        playerHost.post(attempt)
    }

    /**
     * Landscape PiP return mirrors the reliable portrait-return + rotate path:
     * fully reset to plain (no FS) layout, wait for stable landscape GeckoView,
     * then call the same [enterFullscreen] sensor routine (not a separate path).
     */
    private fun schedulePipExitLandscapeFullscreen() {
        val layoutGen = ++pipExitLayoutGeneration
        fullscreenAttemptGeneration += 1
        cancelNativeVideoFit()
        // Plain layout first — same as a clean portrait PiP exit before FS.
        youtubeFullscreenOk = false
        fullscreen = false
        fullscreenReachedLandscape = false
        holdPortraitFullscreen = false
        if (geckoFullscreen) {
            ignoreGeckoFsExitUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 2_000L
            clearGeckoFullscreen()
        }
        sendHelper(
            playerSession,
            JSONObject().put("type", "clearPipChrome").put("reason", "pipExit-land"),
        )
        sendHelper(playerSession, JSONObject().put("type", "exitFullscreen"))
        resetPipAppliedViewChrome()
        applyPlayerLayout()
        pushUiModeFromAppState()
        playerView.requestLayout()
        playerHost.requestLayout()
        waitForStableLandscapeLayout(layoutGen) {
            if (layoutGen != pipExitLayoutGeneration || appInPip || !playerOpen) {
                return@waitForStableLandscapeLayout
            }
            resetPipAppliedViewChrome()
            applyPlayerLayout()
            focusPlayerSession()
            // Same sensor-rotation fullscreen routine (retries + fallback included).
            enterFullscreen(requestYoutube = true, fromGecko = false)
            // One verify+retry when the first sensor enter misses real YT chrome.
            playerHost.postDelayed({
                if (layoutGen != pipExitLayoutGeneration || appInPip || !playerOpen) return@postDelayed
                if (!isLandscape() || !fullscreen) return@postDelayed
                if (youtubeFullscreenOk) return@postDelayed
                Log.i(TAG, "pipExit land FS verify miss — one sensor retry")
                enterFullscreen(requestYoutube = true, fromGecko = false)
            }, 1_800L)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            appInPip = true
            val path = when {
                pipManualEnterAttempted -> "enterPictureInPictureMode"
                lastPipEnterPath == "autoEnterEnabled" -> "autoEnterEnabled"
                else -> "autoEnterEnabled"
            }
            lastPipEnterPath = path
            pipManualEnterAttempted = false
            Log.i(TAG, "pipEnter path=$path (onPictureInPictureModeChanged)")
            if (pipSavedChrome == null) pipSavedChrome = capturePipChrome()
            cancelPendingFullscreenWork("pipEnter")
            pendingSensorFullscreen = false
            miniPlayer = false
            // Keep immersive host chrome while PiP; page fill waits for size.
            fullscreen = true
            youtubeFullscreenOk = false
            // Activity is paused in Android PiP; keep the compositor session
            // active so TextureView surfaceChanged can still resize the page.
            try {
                playerSession.setActive(true)
            } catch (_: Exception) {
            }
            showPipCoverOverlay()
            // PiP-only chrome reset + fill on real surface size (not rotation/FS path).
            resetPlaybackChrome(
                reason = if (isLandscape()) "pipEnter-landFs" else "pipEnter-portrait",
                targetMode = "pip",
            )
            applyPlayerLayout()
            pushUiModeFromAppState()
            publishPipParams("pipEnter")
            val requireChange = isLandscape()
            armLayoutOnSizeChange("pipEnter", requireChange = requireChange) { w, h ->
                applyPipLayoutForSurface(w, h, "pipEnter")
            }
            startPipGeckoSizeTracking()
            // Safety: never leave the cover up if settle is cancelled.
            playerHost.postDelayed({
                if (appInPip && ::pipCover.isInitialized && pipCover.visibility == View.VISIBLE) {
                    val w = playerView.width
                    val h = playerView.height
                    if (w >= 2 && h >= 2) applyPipLayoutForSurface(w, h, "pipEnter-safety")
                    hidePipCoverOverlay()
                }
            }, 1_200L)
            playing = true
            userPausedPlayback = false
            ignoreUserPauseUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 4_000L
            lastPlayerUserTouchElapsed = 0L
            // Keep playback going — do not force a helper play/seek that can
            // jump to a stale URL t= / local resume position.
            try {
                geckoMedia?.play()
            } catch (_: Exception) {
            }
            startPlaybackService(force = true)
            logPipGeometry("pipEnter")
        } else if (playerOpen) {
            // Preserve play state across exit before clearing the latch — chrome
            // reset often emits a mediaSession pause that would otherwise stick.
            val keepPlaying = playing && !userPausedPlayback
            appInPip = false
            hidePipCoverOverlay()
            clearSizeLayoutArm()
            stopPipGeckoSizeTracking()
            pipExitLayoutGeneration += 1
            sizeLayoutGeneration += 1
            suppressSurfaceRebindUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 2_500L
            suppressLocalResumeUntilElapsed =
                android.os.SystemClock.elapsedRealtime() + 5_000L
            if (keepPlaying) {
                playing = true
                userPausedPlayback = false
                ignorePipExitPauseUntilElapsed =
                    android.os.SystemClock.elapsedRealtime() + 5_000L
                ignoreUserPauseUntilElapsed =
                    android.os.SystemClock.elapsedRealtime() + 5_000L
                try {
                    geckoMedia?.play()
                } catch (_: Exception) {
                }
                sendHelper(
                    playerSession,
                    JSONObject()
                        .put("type", "play")
                        .put("expectedVideoId", expectedVideoId ?: "")
                        .put("reason", "pipExitKeepPlaying")
                        .put("force", true),
                )
                startPlaybackService(force = true)
            }
            // Undo ALL PiP-only page CSS before any layout / FS logic.
            sendHelper(
                playerSession,
                JSONObject().put("type", "clearPipChrome").put("reason", "pipExit"),
            )
            restorePipChromeBeforeLayout(pipSavedChrome)
            val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            Log.i(
                TAG,
                "pipExit landscape=$landscape fs=$fullscreen geckoFs=$geckoFullscreen " +
                    "youtubeOk=$youtubeFullscreenOk " +
                    "scale=${playerView.scaleX} pv=${playerView.width}x${playerView.height} " +
                    "fitBase=${fitBaseW}x$fitBaseH path=$lastPipEnterPath",
            )
            sendHelper(
                playerSession,
                JSONObject().put("type", "dumpPlayerLayout").put("reason", "pipExit"),
            )
            if (!landscape) {
                // c8b93f9 portrait exit: clear immersive + one repair cycle.
                restoreBrowseFocusability()
                showSystemBars()
                playerHost.post {
                    if (appInPip) return@post
                    resetPipAppliedViewChrome()
                    sendHelper(
                        playerSession,
                        JSONObject()
                            .put("type", "clearPipChrome")
                            .put("reason", "pipExit-portrait"),
                    )
                    if (fullscreen || geckoFullscreen || youtubeFullscreenOk) {
                        exitFullscreen()
                    } else {
                        resetPlayerViewLayout()
                        applyPlayerLayout()
                        pushUiModeFromAppState()
                        schedulePostExitLayoutRepair("pipExit-portrait")
                    }
                }
            } else {
                // Plain reset first, then the normal sensor FS enter once stable.
                playerHost.post {
                    if (appInPip || !playerOpen) return@post
                    schedulePipExitLandscapeFullscreen()
                }
            }
        } else {
            appInPip = false
            hidePipCoverOverlay()
            clearSizeLayoutArm()
            stopPipGeckoSizeTracking()
            pipSavedChrome = null
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clearStalePipIfNeeded("config")
        if (appInPip || isInPictureInPictureMode) {
            // PiP-only: keep MATCH_PARENT + refill when the surface size moves.
            cancelNativeVideoFit()
            resetPlayerViewLayout()
            applyPlayerLayout()
            pushUiModeFromAppState()
            publishPipParams("config")
            armLayoutOnSizeChange("config-pip", requireChange = true) { w, h ->
                applyPipLayoutForSurface(w, h, "config")
            }
        }
        applyOrientation(newConfig)
    }

    private fun applyOrientation(config: Configuration) {
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!landscape && suppressFullscreenUntilPortrait) {
            Log.i(TAG, "portrait reached — clear suppressFullscreenUntilPortrait")
            suppressFullscreenUntilPortrait = false
            suppressFullscreenUntilElapsed = 0L
        }
        // After manual FS that started in portrait: stay USER_PORTRAIT until upright.
        if (lockPortraitAfterFsExit) {
            if (!landscape) {
                lockPortraitAfterFsExit = false
                if (!holdPortraitFullscreen && !fullscreen) {
                    requestedOrientation = preferredSensorOrientation()
                }
            } else {
                // Still landscape on display — do not re-enter.
                return
            }
        }
        if (fullscreen && landscape) {
            fullscreenReachedLandscape = true
            pendingPortraitExit?.let { playerHost.removeCallbacks(it) }
            pendingPortraitExit = null
            val sensorMode = preferredSensorOrientation()
            if (!holdPortraitFullscreen && requestedOrientation != sensorMode) {
                requestedOrientation = sensorMode
            }
            if (nativeVideoFit) scheduleVideoFitTransform()
            focusPlayerSession()
        }
        val canAutoEnter =
            prefs.autoFullscreenLandscape &&
                !fullscreen &&
                !suppressFullscreenUntilPortrait &&
                android.os.SystemClock.elapsedRealtime() >= suppressFullscreenUntilElapsed &&
                OrientationPolicy.shouldEnterFullscreen(landscape, playerOpen && !miniPlayer)
        if (canAutoEnter) {
            if (!isPlayerMediaReady()) {
                pendingSensorFullscreen = true
                sensorFullscreenDeferred = true
                Log.i(TAG, "defer sensor FS until media ready")
            } else {
                pendingSensorFullscreen = false
                enterFullscreen(requestYoutube = true, fromGecko = false)
            }
        } else if (
            OrientationPolicy.shouldExitFullscreen(
                isLandscape = landscape,
                fullscreen = fullscreen,
                holdPortraitFullscreen = holdPortraitFullscreen,
            ) && !isInPictureInPictureMode
        ) {
            pendingPortraitExit?.let { playerHost.removeCallbacks(it) }
            val keepPlaying = playing && !userPausedPlayback
            val exit = Runnable {
                pendingPortraitExit = null
                if (isLandscape() || !fullscreen || holdPortraitFullscreen) return@Runnable
                if (isInPictureInPictureMode) return@Runnable
                ignoreUserPauseUntilElapsed = android.os.SystemClock.elapsedRealtime() + 2000L
                Log.i(TAG, "portrait exit after debounce")
                exitFullscreen()
                if (keepPlaying) {
                    userPausedPlayback = false
                    playing = true
                    try {
                        geckoMedia?.play()
                    } catch (_: Exception) {
                    }
                    sendHelper(
                        playerSession,
                        JSONObject()
                            .put("type", "play")
                            .put("expectedVideoId", expectedVideoId ?: "")
                            .put("reason", "orientationExit")
                            .put("force", true),
                    )
                    updateMiniPlayButton()
                }
            }
            pendingPortraitExit = exit
            playerHost.postDelayed(exit, 500L)
        }
        if (playerOpen && !fullscreen) {
            applyPlayerLayout()
        }
    }

    /** Prefer the app latch so a sticky Activity PiP flag cannot block FS forever. */
    private fun effectivelyInPip(): Boolean = appInPip

    /**
     * When Android already reports out of PiP, drop any stale app latch and
     * push a fresh uiMode to the helper.
     */
    private fun clearStalePipIfNeeded(from: String) {
        if (appInPip && !isInPictureInPictureMode) {
            Log.i(TAG, "clear stale pip flag from=$from")
            appInPip = false
            hidePipCoverOverlay()
            clearSizeLayoutArm()
            stopPipGeckoSizeTracking()
            cancelNativeVideoFit()
            // Failed / aborted Home→PiP can leave mode-pip + exited YT FS chrome.
            sendHelper(
                playerSession,
                JSONObject().put("type", "clearPipChrome").put("reason", "stalePip-$from"),
            )
            pushUiModeFromAppState()
        }
    }

    /** Recompute helper uiMode from current app chrome (never leave mode=pip stuck). */
    private fun pushUiModeFromAppState() {
        if (!playerOpen) return
        val mode = when {
            appInPip -> "pip"
            miniPlayer -> "mini"
            fullscreen -> "fullscreen"
            else -> "expanded"
        }
        sendHelper(
            playerSession,
            JSONObject().put("type", "setUiMode").put("mode", mode),
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && canRunFullscreenHelpers() && fullscreen && !youtubeFullscreenOk) {
            Log.i(TAG, "onWindowFocusChanged focus gained — refocus player session")
            focusPlayerSession()
        }
    }

    private fun preferredSensorOrientation(): Int =
        if (prefs.reversePortrait) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }

    private fun applySensorOrientationPolicy() {
        if (holdPortraitFullscreen) return
        if (lockPortraitAfterFsExit) return
        if (suppressFullscreenUntilPortrait) return
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) return
        requestedOrientation = preferredSensorOrientation()
    }

    private fun isPlayerMediaReady(): Boolean {
        if (playing) return true
        if (videoPixelW > 0 && videoPixelH > 0) return true
        return false
    }

    private fun maybeEnterPendingSensorFullscreen() {
        if (!pendingSensorFullscreen) return
        if (!prefs.autoFullscreenLandscape) {
            pendingSensorFullscreen = false
            sensorFullscreenDeferred = false
            return
        }
        if (!playerOpen || miniPlayer || fullscreen || isInPictureInPictureMode) return
        if (lockPortraitAfterFsExit || suppressFullscreenUntilPortrait) return
        if (!isLandscape()) return
        if (!isPlayerMediaReady()) return
        pendingSensorFullscreen = false
        sensorFullscreenDeferred = true
        Log.i(TAG, "pending sensor FS — media ready")
        enterFullscreen(requestYoutube = true, fromGecko = false)
    }

    private fun inUserPauseGrace(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < ignoreUserPauseUntilElapsed) return true
        if (now < autoAdvancingUntilElapsed) return true
        if (forcePlayArmed) return true
        if (playbackConfirmedAtElapsed > 0L && now - playbackConfirmedAtElapsed < 2500L) return true
        return false
    }

    /**
     * True for pauses that belong to load / near-end / queue-advance churn rather
     * than an explicit user tap. The 2.5s post-confirm grace alone does not cover
     * the ending-clip pause that lands 2ms after [openPlayer].
     */
    private fun shouldIgnoreTransientUserPause(reason: String, pauseId: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val msSinceTouch =
            if (lastPlayerUserTouchElapsed > 0L) now - lastPlayerUserTouchElapsed else null
        val inGrace =
            inUserPauseGrace() || now < autoAdvancingUntilElapsed
        return UserPausePolicy.shouldIgnoreTransient(
            reason = reason,
            msSinceTrustedInput = msSinceTouch,
            inGrace = inGrace,
            forcePlayArmed = forcePlayArmed,
            pauseId = pauseId,
            expectedId = expectedVideoId,
        )
    }

    private fun focusPlayerSession() {
        try {
            // Browse must not own the focused Gecko tab — requestFullscreen is
            // denied with "not in the currently focused tab" after rotation.
            browseSession.setFocused(false)
            browseView.isFocusable = false
            browseView.isFocusableInTouchMode = false
            browseView.clearFocus()
            playerView.isFocusable = true
            playerView.isFocusableInTouchMode = true
            playerSession.setActive(true)
            playerSession.setFocused(true)
            playerView.requestFocus()
            playerView.requestFocusFromTouch()
            Log.i(
                TAG,
                "focusPlayerSession playerFocused=${playerView.isFocused} " +
                    "browseFocused=${browseView.isFocused} window=${hasWindowFocus()}",
            )
        } catch (e: Exception) {
            Log.w(TAG, "focusPlayerSession: ${e.message}")
        }
    }

    private fun restoreBrowseFocusability() {
        try {
            browseView.isFocusable = true
            browseView.isFocusableInTouchMode = true
        } catch (_: Exception) {
        }
    }

    fun onYouViewPrefsChanged() {
        if (!::prefs.isInitialized) return
        applyTabVisibility(selectFirstVisible = false)
        applySensorOrientationPolicy()
        pushPrefsToHelper()
        Log.i(TAG, "prefs applied ${prefs.toHelperPayload()}")
    }

    private fun pushPrefsToHelper() {
        if (!::prefs.isInitialized) return
        val payload = prefs.toHelperPayload()
        sendHelper(browseSession, payload)
        sendHelper(playerSession, payload)
    }

    private fun openYouViewSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun firstVisibleHomeTab(): HomeTab {
        if (prefs.tabHomeVisible) return HomeTab.HOME
        if (prefs.tabShortsVisible) return HomeTab.SHORTS
        if (prefs.tabSubscriptionsVisible) return HomeTab.SUBSCRIPTIONS
        return HomeTab.LIBRARY
    }

    private fun applyTabVisibility(selectFirstVisible: Boolean) {
        if (!::bottomBar.isInitialized || !::prefs.isInitialized) return
        val menu = bottomBar.menu
        menu.findItem(R.id.tab_home)?.isVisible = prefs.tabHomeVisible
        menu.findItem(R.id.tab_shorts)?.isVisible = prefs.tabShortsVisible
        menu.findItem(R.id.tab_subscriptions)?.isVisible = prefs.tabSubscriptionsVisible
        menu.findItem(R.id.tab_library)?.isVisible = true
        menu.findItem(R.id.tab_queue)?.isVisible = prefs.tabQueueVisible

        val selected = bottomBar.selectedItemId
        val selectedVisible = menu.findItem(selected)?.isVisible == true
        if (selectFirstVisible || !selectedVisible) {
            val firstId = listOf(
                R.id.tab_home to prefs.tabHomeVisible,
                R.id.tab_shorts to prefs.tabShortsVisible,
                R.id.tab_subscriptions to prefs.tabSubscriptionsVisible,
                R.id.tab_library to true,
                R.id.tab_queue to prefs.tabQueueVisible,
            ).firstOrNull { it.second }?.first ?: R.id.tab_library
            if (bottomBar.selectedItemId != firstId) {
                bottomBar.selectedItemId = firstId
            }
        }
        bindLibraryTabLongPress()
    }

    private fun applyCachedLibraryAvatar() {
        if (!::avatarStore.isInitialized || !::bottomBar.isInitialized) return
        val bmp = avatarStore.loadCachedBitmap()
        if (bmp != null) {
            val size = (24f * resources.displayMetrics.density).toInt().coerceAtLeast(48)
            applyLibraryAvatar(avatarStore.circularDrawable(bmp, size), tinted = false)
        } else {
            applyLibraryAvatar(avatarStore.defaultIcon(), tinted = true)
        }
    }

    private fun applyLibraryAvatar(drawable: Drawable, tinted: Boolean) {
        if (!::bottomBar.isInitialized) return
        val item = bottomBar.menu.findItem(R.id.tab_library) ?: return
        item.icon = drawable
        // Avatar bitmaps must not be recolored by the nav tint; the default
        // silhouette still uses the shared itemIconTintList.
        MenuItemCompat.setIconTintList(
            item,
            if (tinted) bottomBar.itemIconTintList else null,
        )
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
        clearStalePipIfNeeded("enterFullscreen")
        if (effectivelyInPip()) {
            Log.i(TAG, "enterFullscreen ignored (pip)")
            return
        }
        if (miniPlayer ||
            android.os.SystemClock.elapsedRealtime() < suppressFullscreenUntilElapsed ||
            lockPortraitAfterFsExit ||
            suppressFullscreenUntilPortrait
        ) {
            Log.i(TAG, "enterFullscreen ignored (mini/suppressed/lockPortrait)")
            clearGeckoFullscreen()
            return
        }
        val already = fullscreen
        val landscape = isLandscape()
        val tryYoutube = requestYoutube && !fromGecko && !youtubeFullscreenOk
        val deferred = sensorFullscreenDeferred
        Log.i(
            TAG,
            "enterFullscreen requestYoutube=$requestYoutube fromGecko=$fromGecko " +
                "tryYoutube=$tryYoutube already=$already landscape=$landscape " +
                "deferred=$deferred geckoFs=$geckoFullscreen youtubeOk=$youtubeFullscreenOk " +
                "trustedOnlyPref=$fullscreenTrustedOnlyPref " +
                "horizontal=${horizontalVideo()} diag=$lastVideoDiag",
        )
        // Drop leftover mode-pip / plain-layout from a refused Home→PiP so YT
        // chrome (header hide) can enter cleanly on the next manual FS.
        // Do NOT call resetPlaybackChrome here — it exits YT FS and exhausts
        // the fullscreen enter budget (regression in d93a9a6).
        sendHelper(
            playerSession,
            JSONObject().put("type", "clearPipChrome").put("reason", "enterFullscreen"),
        )
        fullscreen = true
        miniPlayer = false
        pendingSensorFullscreen = false
        lockPortraitAfterFsExit = false
        // Always bump when retrying YouTube chrome so a stale nativeFit fallback
        // timer cannot re-stick after DEBUG_ENTER_FULLSCREEN / PiP re-enter.
        if (tryYoutube || !already) {
            fullscreenAttemptGeneration += 1
        }
        if (fromGecko) {
            holdPortraitFullscreen = !landscape
            if (!youtubeFullscreenOk) {
                cancelNativeVideoFit()
            }
            if (!already) fullscreenReachedLandscape = landscape
            if (horizontalVideo() && !landscape) {
                holdPortraitFullscreen = true
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else if (landscape) {
            cancelNativeVideoFit()
            fullscreenReachedLandscape = true
            holdPortraitFullscreen = false
            requestedOrientation = preferredSensorOrientation()
            captureFitBaseFromPlayerView()
        } else {
            cancelNativeVideoFit()
            holdPortraitFullscreen = true
            if (!already) fullscreenReachedLandscape = false
            if (horizontalVideo()) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        hideSystemBars()
        // Clear root system-bar padding synchronously. Waiting on the insets
        // listener alone can leave the first landscape layout short of the
        // display (black band under a "fit" YouTube FS page).
        clearImmersiveRootPadding()
        resetPlayerViewLayout()
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        focusPlayerSession()
        logFullscreenTrustedPref()
        val now = android.os.SystemClock.elapsedRealtime()
        // Deferred enters need a long ignore window so retries that clear bare
        // DOM FS cannot bounce us out before slow emulator YT chrome lands.
        ignoreGeckoFsExitUntilElapsed = now + if (deferred) 10_000L else 1_500L
        val reason = if (landscape && !fromGecko) "sensor" else if (fromGecko) "gecko" else "manual"
        val gen = fullscreenAttemptGeneration
        if (tryYoutube) {
            scheduleYoutubeFullscreenEnter(
                reason = reason,
                tryYoutube = true,
                gen = gen,
                resetBudget = true,
                prompt = deferred,
            )
            scheduleFullscreenRetry()
            // After a media-ready wait, keep retrying YT chrome — do not fall back
            // to nativeVideoFit until much later (emulator load can take tens of s).
            scheduleNativeFitFallback(
                reason = if (landscape) "sensor" else "manual",
                delayMs = if (deferred) 12_000L else 3_000L,
            )
            sensorFullscreenDeferred = false
        } else {
                sendHelper(
                    playerSession,
                    JSONObject()
                        .put("type", "enterFullscreen")
                        .put("requestYoutube", false)
                        .put("alreadyFullscreen", youtubeFullscreenOk)
                        .put("reason", reason)
                        .put("surfaceWidth", playerView.width)
                        .put("surfaceHeight", playerView.height),
                )
            if (youtubeFullscreenOk) {
                resetPlayerViewLayout()
                applyPlayerLayout()
            }
        }
        if (nativeVideoFit) scheduleVideoFitTransform()
    }

    /** Drop nativeFit scale and mark real YouTube chrome as confirmed. */
    private fun onYoutubeFullscreenConfirmed(source: String) {
        if (!fullscreen) return
        logFullscreenNativeGeometry("confirm:$source")
        if (!appInPip && !geckoViewCoversDisplay()) {
            Log.i(
                TAG,
                "youtubeFullscreen deferred — gecko short of display source=$source " +
                    "detail=${geckoViewDisplayCoverageDetail()}",
            )
            recoverFullscreenDisplayCoverage("confirm:$source")
            return
        }
        val hadFit = nativeVideoFit || playerView.scaleX != 1f || playerView.scaleY != 1f
        youtubeFullscreenOk = true
        fullscreenAttemptGeneration += 1
        fsCssViewportRecoveries = 0
        fsCssViewportPendingEnter?.let { playerHost.removeCallbacks(it) }
        fsCssViewportPendingEnter = null
        fsDisplayCoverRecoveries = 0
        fsDisplayCoverPending?.let { playerHost.removeCallbacks(it) }
        fsDisplayCoverPending = null
        cancelNativeVideoFit()
        resetPlayerViewLayout()
        applyPlayerLayout()
        Log.i(
            TAG,
            "youtubeFullscreen confirmed source=$source clearedFit=$hadFit " +
                "scale=${playerView.scaleX} player=${playerView.width}x${playerView.height}",
        )
        requestPlayerResize("fsConfirmed:$source")
    }

    private fun displayBoundsPx(): Rect {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds
        } else {
            @Suppress("DEPRECATION")
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun clearImmersiveRootPadding() {
        val root = findViewById<View>(R.id.root)
        root.setPadding(0, 0, 0, 0)
    }

    private fun logFullscreenNativeGeometry(tag: String) {
        if (!::playerView.isInitialized || !::playerHost.isInitialized) return
        val gvLoc = IntArray(2)
        val hostLoc = IntArray(2)
        playerView.getLocationOnScreen(gvLoc)
        playerHost.getLocationOnScreen(hostLoc)
        val decor = window.decorView
        val decorLoc = IntArray(2)
        decor.getLocationOnScreen(decorLoc)
        val bounds = displayBoundsPx()
        val insets = ViewCompat.getRootWindowInsets(decor)
        val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars())
        val root = findViewById<View>(R.id.root)
        Log.i(
            TAG,
            "fsNativeGeom tag=$tag " +
                "gv=${gvLoc[0]},${gvLoc[1]} ${playerView.width}x${playerView.height} " +
                "host=${hostLoc[0]},${hostLoc[1]} ${playerHost.width}x${playerHost.height} " +
                "rootPad=${root.paddingLeft},${root.paddingTop},${root.paddingRight},${root.paddingBottom} " +
                "root=${root.width}x${root.height} " +
                "decor=${decorLoc[0]},${decorLoc[1]} ${decor.width}x${decor.height} " +
                "display=${bounds.width()}x${bounds.height()} " +
                "insets=l${bars?.left ?: -1},t${bars?.top ?: -1}," +
                "r${bars?.right ?: -1},b${bars?.bottom ?: -1} " +
                "cover=${geckoViewDisplayCoverageDetail()}",
        )
    }

    private fun geckoViewDisplayCoverageDetail(): String {
        if (!::playerView.isInitialized) return "view-zero"
        val loc = IntArray(2)
        playerView.getLocationOnScreen(loc)
        val bounds = displayBoundsPx()
        return FullscreenDisplayCoveragePolicy.detail(
            viewLeftOnScreen = loc[0],
            viewTopOnScreen = loc[1],
            viewWidth = playerView.width,
            viewHeight = playerView.height,
            displayWidth = bounds.width(),
            displayHeight = bounds.height(),
        )
    }

    private fun geckoViewCoversDisplay(): Boolean =
        geckoViewDisplayCoverageDetail() == "cover"

    /**
     * GeckoView shorter than the display → page "fits" a too-small view and a
     * black band remains. Re-apply immersive + zero insets, force the host to
     * display size, nudge, and re-verify YT FS.
     */
    private fun recoverFullscreenDisplayCoverage(reason: String) {
        if (appInPip || !fullscreen || youtubeFullscreenOk) return
        if (!::playerView.isInitialized || !::playerHost.isInitialized) return
        fsDisplayCoverPending?.let { playerHost.removeCallbacks(it) }
        if (fsDisplayCoverRecoveries >= 3) {
            Log.w(TAG, "fs display cover recover budget exhausted reason=$reason")
            return
        }
        fsDisplayCoverRecoveries += 1
        logFullscreenNativeGeometry("recover-before:$reason")
        Log.i(
            TAG,
            "fs display cover recover reason=$reason n=$fsDisplayCoverRecoveries " +
                "detail=${geckoViewDisplayCoverageDetail()}",
        )
        hideSystemBars()
        clearImmersiveRootPadding()
        ViewCompat.requestApplyInsets(findViewById(R.id.root))
        forceFullscreenContainerToDisplay("recover:$reason")
        resetPlayerViewLayout()
        applyPlayerLayout()
        // applyPlayerLayout resets MATCH_CONSTRAINT; pin to display again after.
        forceFullscreenContainerToDisplay("recover-pin:$reason")
        playerView.requestLayout()
        playerHost.requestLayout()
        findViewById<View>(R.id.root).requestLayout()
        nudgePlayerViewSizeForCssViewport()
        requestPlayerResize("fs-display-cover:$reason")
        val gen = fullscreenAttemptGeneration
        val n = fsDisplayCoverRecoveries
        val run = Runnable {
            if (gen != fullscreenAttemptGeneration) return@Runnable
            if (!fullscreen || youtubeFullscreenOk || appInPip) return@Runnable
            logFullscreenNativeGeometry("recover-after:$reason#$n")
            if (!geckoViewCoversDisplay() && fsDisplayCoverRecoveries < 3) {
                recoverFullscreenDisplayCoverage("retry:$reason")
                return@Runnable
            }
            scheduleYoutubeFullscreenEnter(
                reason = "after-display-cover:$reason",
                tryYoutube = true,
                gen = gen,
                resetBudget = true,
            )
        }
        fsDisplayCoverPending = run
        playerHost.postDelayed(run, 350L)
    }

    private fun forceFullscreenContainerToDisplay(reason: String) {
        if (!::playerHost.isInitialized) return
        val bounds = displayBoundsPx()
        val w = bounds.width().coerceAtLeast(1)
        val h = bounds.height().coerceAtLeast(1)
        val params = playerHost.layoutParams as? ConstraintLayout.LayoutParams ?: return
        params.width = w
        params.height = h
        params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
        params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        params.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        playerHost.layoutParams = params
        Log.i(TAG, "force FS container display ${w}x${h} reason=$reason")
    }

    private fun requestPlayerResize(reason: String) {
        if (!playerOpen) return
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "dispatchPlayerResize")
                .put("reason", reason),
        )
    }

    /**
     * After PiP / FS exit / orientation / expand: spaced resize + page-offset
     * resets over ~2.5s so the window can settle (burst retries exhausted too fast).
     */
    private fun schedulePostExitLayoutRepair(reason: String) {
        val gen = ++layoutRepairGeneration
        layoutRepairActive = true
        layoutRepairArmedReason = reason
        layoutRepairAwaitingOk = true
        val delays = LAYOUT_REPAIR_DELAYS_MS
        Log.i(
            TAG,
            "layout repair armed reason=$reason passes=${delays.size} " +
                "delays=${delays.joinToString(",")}",
        )
        playerHost.post {
            if (gen != layoutRepairGeneration) return@post
            if (fullscreen || miniPlayer || appInPip) {
                layoutRepairActive = false
                return@post
            }
            resetPlayerViewLayout()
            applyPlayerLayout()
            playerView.requestLayout()
            playerHost.requestLayout()
        }
        delays.forEachIndexed { index, delayMs ->
            playerHost.postDelayed({
                if (gen != layoutRepairGeneration) return@postDelayed
                if (fullscreen || miniPlayer || appInPip) {
                    layoutRepairActive = false
                    return@postDelayed
                }
                val pass = index + 1
                Log.i(TAG, "layout repair pass=$pass/${delays.size} reason=$reason delay=${delayMs}ms")
                runLayoutRepairPass("$reason#$pass", gen)
                if (pass == delays.size) {
                    layoutRepairActive = false
                    Log.i(TAG, "layout repair schedule complete reason=$reason")
                    // After the full cycle, if no matching ok arrived, recover.
                    playerHost.postDelayed({
                        if (gen != layoutRepairGeneration) return@postDelayed
                        if (!layoutRepairAwaitingOk) return@postDelayed
                        if (fullscreen || miniPlayer || appInPip) return@postDelayed
                        Log.w(TAG, "layout repair failed — recoverPlayerLayout reason=$reason")
                        layoutRepairAwaitingOk = false
                        resetPlayerViewLayout()
                        applyPlayerLayout()
                        sendHelper(
                            playerSession,
                            JSONObject()
                                .put("type", "recoverPlayerLayout")
                                .put("reason", "after-repair:$reason"),
                        )
                    }, 350L)
                }
            }, delayMs)
        }
    }

    private fun runLayoutRepairPass(reason: String, gen: Int) {
        if (gen != layoutRepairGeneration) return
        if (!playerOpen || fullscreen || miniPlayer || appInPip) return
        resetPlayerViewLayout()
        sendHelper(
            playerSession,
            JSONObject()
                .put("type", "resetPageLayout")
                .put("reason", reason)
                .put("forceRelayout", true),
        )
        requestPlayerResize(reason)
        sendHelper(
            playerSession,
            JSONObject().put("type", "checkVideoSize").put("reason", reason),
        )
    }

    /**
     * Wait for window focus + player layout after configuration change before
     * asking the page to requestFullscreen (avoids focused-tab denial).
     */
    private fun scheduleYoutubeFullscreenEnter(
        reason: String,
        tryYoutube: Boolean,
        gen: Int,
        resetBudget: Boolean,
        prompt: Boolean = false,
    ) {
        val attempt = object : Runnable {
            var tries = 0
            override fun run() {
                if (gen != fullscreenAttemptGeneration) return
                if (!canRunFullscreenHelpers()) return
                if (!fullscreen || youtubeFullscreenOk) return
                focusPlayerSession()
                val windowOk = hasWindowFocus()
                val viewOk = playerView.width > 0 && playerView.height > 0
                if ((!windowOk || !viewOk) && tries < 12) {
                    tries += 1
                    Log.i(
                        TAG,
                        "enterFullscreen defer reason=$reason try=$tries " +
                            "windowFocus=$windowOk laidOut=$viewOk " +
                            "playerFocus=${playerView.isFocused}",
                    )
                    playerHost.postDelayed(this, 100L)
                    return
                }
                Log.i(
                    TAG,
                    "enterFullscreen send helper reason=$reason try=$tries " +
                        "windowFocus=$windowOk player=${playerView.width}x${playerView.height}",
                )
                sendHelper(
                    playerSession,
                    JSONObject()
                        .put("type", "enterFullscreen")
                        .put("requestYoutube", tryYoutube)
                        .put("alreadyFullscreen", youtubeFullscreenOk)
                        .put("resetBudget", resetBudget)
                        .put("attemptBudget", FullscreenEnterPolicy.MAX_ATTEMPTS)
                        .put("reason", reason)
                        .put("surfaceWidth", playerView.width)
                        .put("surfaceHeight", playerView.height),
                )
            }
        }
        // After a media-ready wait, enter promptly (no extra settle delay).
        val initialDelay = when {
            prompt -> 0L
            reason == "sensor" || reason.startsWith("retry") -> 200L
            else -> 0L
        }
        playerHost.postDelayed(attempt, initialDelay)
    }

    /** Bounded YouTube-handler retries, then nativeVideoFit after the fallback delay. */
    private fun scheduleFullscreenRetry() {
        val gen = fullscreenAttemptGeneration
        listOf(700L, 1400L, 2200L).forEach { delayMs ->
            playerHost.postDelayed({
                if (gen != fullscreenAttemptGeneration) return@postDelayed
                if (!canRunFullscreenHelpers()) return@postDelayed
                if (!fullscreen || youtubeFullscreenOk) return@postDelayed
                Log.i(TAG, "fullscreen retry delay=${delayMs}ms gen=$gen")
                focusPlayerSession()
                if (geckoFullscreen && !youtubeFullscreenOk) {
                    // Clearing bare DOM FS must not look like a user exit.
                    ignoreGeckoFsExitUntilElapsed =
                        android.os.SystemClock.elapsedRealtime() + 2_000L
                    clearGeckoFullscreen()
                }
                scheduleYoutubeFullscreenEnter(
                    reason = "retry-$delayMs",
                    tryYoutube = true,
                    gen = gen,
                    resetBudget = true,
                )
            }, delayMs)
        }
    }

    /** Read back the gecko yaml pref so logcat proves it applies on GV 162. */
    private fun logFullscreenTrustedPref() {
        try {
            GeckoPreferenceController.getGeckoPref(
                "full-screen-api.allow-trusted-requests-only",
            ).accept { pref ->
                val value = pref?.getValue()
                fullscreenTrustedOnlyPref = value as? Boolean
                Log.i(
                    TAG,
                    "geckoPref full-screen-api.allow-trusted-requests-only=" +
                        "$value hasUser=${pref?.getHasUserChangedValue()} " +
                        "type=${pref?.type}",
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "geckoPref readback failed: ${e.message}")
        }
    }

    /**
     * Last-resort native scale when real YouTube chrome never lands. Do NOT treat
     * bare gecko DOM FS as success — that path hides YT controls.
     */
    private fun scheduleNativeFitFallback(reason: String, delayMs: Long = 3_000L) {
        val gen = fullscreenAttemptGeneration
        Log.i(TAG, "fullscreen fallback armed reason=$reason gen=$gen delay=${delayMs}ms")
        playerHost.postDelayed({
            if (gen != fullscreenAttemptGeneration) return@postDelayed
            if (!canRunFullscreenHelpers()) return@postDelayed
            if (!fullscreen || youtubeFullscreenOk) {
                Log.i(TAG, "fullscreen fallback skipped (YT chrome ok) reason=$reason")
                return@postDelayed
            }
            // Still waiting on media for a deferred sensor enter — never fall back.
            if (pendingSensorFullscreen) {
                Log.i(TAG, "fullscreen fallback skipped (media pending) reason=$reason")
                return@postDelayed
            }
            if (nativeVideoFit) return@postDelayed
            // Cold-start / first landscape rotation: recover CSS viewport
            // (nudge then reattach) before locking nativeVideoFit.
            if (isLandscape() && fsCssViewportRecoveries < 2) {
                Log.i(
                    TAG,
                    "fullscreen fallback — CSS viewport recover before nativeVideoFit " +
                        "reason=$reason n=$fsCssViewportRecoveries " +
                        "pv=${playerView.width}x${playerView.height}",
                )
                recoverFullscreenCssViewport(
                    reason = "before-nativeFit:$reason",
                    resendEnter = true,
                )
                playerHost.postDelayed({
                    if (gen != fullscreenAttemptGeneration) return@postDelayed
                    if (!canRunFullscreenHelpers()) return@postDelayed
                    if (!fullscreen || youtubeFullscreenOk || nativeVideoFit) return@postDelayed
                    scheduleNativeFitFallback(reason, 600L)
                }, 900L)
                return@postDelayed
            }
            Log.w(TAG, "fullscreen fallback → nativeVideoFit reason=$reason")
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "dumpFullscreen")
                    .put("reason", "before-nativeFit-$reason"),
            )
            nativeVideoFit = true
            if (isLandscape()) {
                // Never lock GeckoView to a stale portrait fitBase in landscape —
                // that left playerView at 1080×1991 with white bands after PiP.
                fitBaseW = 0
                fitBaseH = 0
                expandedPlayerW = 0
                expandedPlayerH = 0
            } else {
                captureFitBaseFromPlayerView()
            }
            applyPlayerLayout()
            scheduleVideoFitTransform()
        }, delayMs)
    }

    private fun exitFullscreen() {
        val wasFullscreen = fullscreen
        val stillLandscape = isLandscape()
        val wasHoldPortrait = holdPortraitFullscreen
        val forcePortrait = FullscreenExitOrientationPolicy.shouldForcePortrait(
            displayLandscape = stillLandscape,
            holdPortraitFullscreen = wasHoldPortrait,
        )
        Log.i(
            TAG,
            "exitFullscreen was=$wasFullscreen geckoFs=$geckoFullscreen " +
                "landscape=$stillLandscape holdPortrait=$wasHoldPortrait forcePortrait=$forcePortrait",
        )
        pendingPortraitExit?.let { playerHost.removeCallbacks(it) }
        pendingPortraitExit = null
        fullscreen = false
        youtubeFullscreenOk = false
        fullscreenAttemptGeneration += 1
        ignoreGeckoFsExitUntilElapsed = 0L
        fsCssViewportRecoveries = 0
        fsCssViewportPendingEnter?.let { playerHost.removeCallbacks(it) }
        fsCssViewportPendingEnter = null
        fsDisplayCoverRecoveries = 0
        fsDisplayCoverPending?.let { playerHost.removeCallbacks(it) }
        fsDisplayCoverPending = null
        cancelNativeVideoFit()
        fullscreenReachedLandscape = false
        holdPortraitFullscreen = false
        pendingSensorFullscreen = false
        sensorFullscreenDeferred = false
        val now = android.os.SystemClock.elapsedRealtime()
        if (forcePortrait) {
            // Upright sensor, or manual FS that started in portrait: unlock from
            // SENSOR_LANDSCAPE so the display can follow portrait again.
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            lockPortraitAfterFsExit = stillLandscape
            suppressFullscreenUntilPortrait = false
            suppressFullscreenUntilElapsed = now + if (stillLandscape) 2500L else 1200L
        } else {
            // Sensor still landscape: keep landscape display (no portrait snap)
            // and only block auto re-entry until the next portrait change.
            lockPortraitAfterFsExit = false
            suppressFullscreenUntilPortrait = true
            requestedOrientation = preferredSensorOrientation()
            suppressFullscreenUntilElapsed = now + 60_000L
        }
        suppressCollapseUntilElapsed = now + 1000L
        showSystemBars()
        clearGeckoFullscreen()
        restoreBrowseFocusability()
        resetPlayerViewLayout()
        applyPlayerLayout()
        findViewById<View>(R.id.root).requestApplyInsets()
        if (wasFullscreen || playerOpen) {
            sendHelper(
                playerSession,
                JSONObject()
                    .put("type", "exitFullscreen")
                    .put("landscape", stillLandscape),
            )
        }
        // c8b93f9 deferred resize path — do not use resetPlaybackChrome / size-arm
        // here (that broke rotation/manual FS and Back/exit-icon).
        schedulePostExitLayoutRepair("exitFullscreen")
        // Re-enable sensor once upright (force-portrait path only).
        if (forcePortrait && !stillLandscape) {
            playerHost.postDelayed({
                if (!fullscreen && !lockPortraitAfterFsExit) {
                    requestedOrientation = preferredSensorOrientation()
                }
            }, 400L)
        }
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
            lastBrowseUrl = data
            browseSession.loadUri(data)
        }
    }

    /**
     * Opens an http(s) URL in the user's default browser. Leaves Gecko sessions alone.
     * Debounces duplicate launches from redirect + onNewSession pairs.
     */
    private fun openInExternalBrowser(raw: String) {
        if (!UrlPolicy.isHttpOrHttps(raw)) {
            Log.i(TAG, "external open refused (scheme) ${UrlPolicy.describeForLog(raw)}")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (
            raw == lastExternalOpenUrl &&
            now - lastExternalOpenElapsed < EXTERNAL_OPEN_DEBOUNCE_MS
        ) {
            Log.i(TAG, "external open debounced host=${UrlPolicy.hostForLog(raw)}")
            return
        }
        lastExternalOpenUrl = raw
        lastExternalOpenElapsed = now
        Log.i(TAG, "external open host=${UrlPolicy.hostForLog(raw)}")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Log.i(TAG, "external open: no browser for host=${UrlPolicy.hostForLog(raw)}")
            Toast.makeText(this, R.string.blocked_navigation, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Log.w(TAG, "external open failed host=${UrlPolicy.hostForLog(raw)}", t)
        }
    }

    /**
     * After locale / config recreate the activity builds fresh GeckoSessions.
     * Always give browse a document; restore the previous feed URL when known.
     */
    private fun ensureBrowseContent(savedInstanceState: Bundle?) {
        if (!browseSessionNeedsHome) return
        val restored = savedInstanceState?.getString(STATE_BROWSE_URL)
        val url =
            if (!restored.isNullOrBlank() &&
                UrlPolicy.isAllowed(restored) &&
                !UrlPolicy.isWatchUrl(restored)
            ) {
                restored
            } else {
                UrlPolicy.tabUrl(firstVisibleHomeTab())
            }
        lastBrowseUrl = url
        Log.i(
            TAG,
            "ensureBrowseContent url=$url recreate=${savedInstanceState != null} " +
                "restored=${!restored.isNullOrBlank()}",
        )
        browseSession.loadUri(url)
    }

    private fun restorePlayerIfNeeded(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        if (playerOpen) return
        val id = savedInstanceState.getString(STATE_PLAYER_ID) ?: return
        if (id.isBlank()) return
        Log.i(TAG, "restorePlayerIfNeeded id=$id")
        openPlayer(UrlPolicy.watchUrl(id))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_BROWSE_URL, lastBrowseUrl)
        if (playerOpen) {
            currentVideoId?.takeIf { it.isNotBlank() }?.let {
                outState.putString(STATE_PLAYER_ID, it)
            }
        }
    }

    /**
     * Consume Back while immersive so Gecko/YouTube cannot also history.back()
     * into the feed and leave us on home + mini.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_UP &&
            fullscreen &&
            !isInPictureInPictureMode
        ) {
            Log.i(TAG, "Back consumed → exitFullscreen only")
            exitFullscreen()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            queuePanel.visibility == View.VISIBLE -> queuePanel.visibility = View.GONE
            fullscreen && !isInPictureInPictureMode -> exitFullscreen()
            playerOpen && !miniPlayer &&
                android.os.SystemClock.elapsedRealtime() < suppressCollapseUntilElapsed -> {
                Log.i(TAG, "Back collapse suppressed after fullscreen exit")
            }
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

    override fun onResume() {
        super.onResume()
        clearStalePipIfNeeded("onResume")
        if (::prefs.isInitialized) {
            applyTabVisibility(selectFirstVisible = false)
            pushPrefsToHelper()
        }
        // Paused background → foreground often leaves TextureViews blank until
        // the next navigation; rebind browse/player surfaces when docked/expanded.
        // Skip releaseSession rebind right after PiP — it has ANR'd on focus handoff.
        val skipRebind =
            android.os.SystemClock.elapsedRealtime() < suppressSurfaceRebindUntilElapsed
        if (playerOpen) {
            focusPlayerSession()
            if (miniPlayer) {
                if (!skipRebind) refreshBrowseSurface()
                restoreBrowseChrome()
                applyPlayerLayout()
                scheduleMiniTransform()
            } else if (!fullscreen) {
                if (!skipRebind) refreshPlayerSurface()
                applyPlayerLayout()
            } else if (!skipRebind) {
                refreshPlayerSurface()
            }
            if (!appInPip) pushUiModeFromAppState()
        } else if (::browseView.isInitialized && !skipRebind) {
            refreshBrowseSurface()
        }
    }

    private fun refreshPlayerSurface() {
        if (!::playerView.isInitialized || !::playerSession.isInitialized) return
        playerSession.setActive(true)
        try {
            if (playerView.session == playerSession) {
                playerView.releaseSession()
            }
            playerView.setSession(playerSession)
        } catch (e: Exception) {
            Log.w(TAG, "refreshPlayerSurface: ${e.message}")
            try {
                playerView.setSession(playerSession)
            } catch (e2: Exception) {
                Log.w(TAG, "refreshPlayerSurface retry: ${e2.message}")
            }
        }
        playerView.invalidate()
        playerView.requestLayout()
    }

    override fun onDestroy() {
        debugHookReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            debugHookReceiver = null
        }
        // Close sessions created for this activity instance so locale recreate
        // does not leak Gecko processes / blank orphaned views.
        if (::browseSession.isInitialized) {
            try { browseSession.close() } catch (_: Exception) {}
        }
        stopPipGeckoSizeTracking()
        if (::playerSession.isInitialized) {
            try { playerSession.close() } catch (_: Exception) {}
        }
        if (instance == this) instance = null
        super.onDestroy()
    }

    private fun notificationPermissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (notificationPermissionGranted()) {
            Log.i(TAG, "notification permission already granted")
            return
        }
        Log.i(TAG, "requesting POST_NOTIFICATIONS")
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun maybeRequestNotificationPermissionForPlayback() {
        if (Build.VERSION.SDK_INT < 33) return
        if (notificationPermissionGranted()) return
        // Foreground media notifications are often exempt, but still ask once so
        // the shade / lock-screen media card is not silently suppressed on OEMs.
        Log.i(TAG, "POST_NOTIFICATIONS missing while starting playback — requesting")
        requestNotificationPermission()
    }

    companion object {
        private const val TAG = "YouViewNav"
        private const val STATE_BROWSE_URL = "browse_url"
        private const val STATE_PLAYER_ID = "player_id"
        private const val EXTERNAL_OPEN_DEBOUNCE_MS = 800L
        /** Spaced over ~2.5s so portrait-after-PiP can settle before giving up. */
        private val LAYOUT_REPAIR_DELAYS_MS = longArrayOf(150L, 400L, 800L, 1_500L, 2_500L)
        const val ACTION_DEBUG_SEEK_NEAR_END = "app.youview.DEBUG_SEEK_NEAR_END"
        const val ACTION_DEBUG_QUEUE = "app.youview.DEBUG_QUEUE"
        const val ACTION_DEBUG_OPEN_SETTINGS = "app.youview.DEBUG_OPEN_SETTINGS"
        const val ACTION_DEBUG_ENTER_FULLSCREEN = "app.youview.DEBUG_ENTER_FULLSCREEN"
        const val ACTION_DEBUG_DUMP_FULLSCREEN = "app.youview.DEBUG_DUMP_FULLSCREEN"
        const val ACTION_DEBUG_MEDIA_SESSION = "app.youview.DEBUG_MEDIA_SESSION"

        const val STRATEGY_PLAINLINK = "plainlink"

        var instance: MainActivity? = null

        /** Reject document.title placeholders like "YouTube". */
        fun sanitizeTitle(raw: String?): String {
            val t = raw?.removeSuffix(" - YouTube")?.trim().orEmpty()
            if (t.isBlank() || t.equals("YouTube", ignoreCase = true)) return ""
            return t
        }
    }
}

/** Pre-PiP GeckoView / fit chrome restored exactly on exit (before layout/FS). */
private data class PipSavedChrome(
    val nativeVideoFit: Boolean,
    val youtubeFullscreenOk: Boolean,
    val fullscreen: Boolean,
    val fitBaseW: Int,
    val fitBaseH: Int,
    val expandedPlayerW: Int,
    val expandedPlayerH: Int,
    val playerViewW: Int,
    val playerViewH: Int,
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float,
    val pivotX: Float,
    val pivotY: Float,
)
