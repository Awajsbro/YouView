package app.youview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle

/**
 * Foreground media playback service that owns an Android [MediaSessionCompat].
 *
 * Without a session token attached to [MediaStyle], Android only shows a plain
 * notification — not the system media player card (artwork background, seek bar,
 * lock-screen controls) that Firefox/YouTube get via Gecko's own session.
 */
class PlaybackService : Service() {
    private var mediaSession: MediaSessionCompat? = null
    private var title: String = ""
    private var artist: String = ""
    private var videoId: String = ""
    private var playing: Boolean = false
    private var positionMs: Long = 0L
    private var durationMs: Long = 0L
    private var hasNext: Boolean = false
    private var artwork: Bitmap? = null
    private var lastNotificationKey: String = ""
    private var positionAnchorElapsed: Long = 0L
    private var positionAnchorMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        mediaSession = MediaSessionCompat(this, "youview_playback").also { session ->
            session.setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    pendingFlags(),
                ),
            )
            session.setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    Log.i(TAG, "sessionCallback onPlay")
                    MainActivity.instance?.playFromNotification()
                }

                override fun onPause() {
                    Log.i(TAG, "sessionCallback onPause")
                    MainActivity.instance?.pauseFromNotification()
                }

                override fun onSkipToNext() {
                    Log.i(TAG, "sessionCallback onSkipToNext")
                    MainActivity.instance?.playNextFromQueue("mediaSessionNext")
                }

                override fun onSkipToPrevious() {
                    Log.i(TAG, "sessionCallback onSkipToPrevious")
                    MainActivity.instance?.seekOrPreviousFromNotification(positionMs)
                }

                override fun onSeekTo(pos: Long) {
                    Log.i(TAG, "sessionCallback onSeekTo posMs=$pos")
                    MainActivity.instance?.seekFromNotification(pos / 1000.0)
                    // Optimistic UI so the scrubber does not jump back.
                    positionMs = pos.coerceAtLeast(0L)
                    positionAnchorMs = positionMs
                    positionAnchorElapsed = SystemClock.elapsedRealtime()
                    publishPlaybackState()
                }

                override fun onStop() {
                    Log.i(TAG, "sessionCallback onStop")
                    MainActivity.instance?.pauseFromNotification()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    mediaSession?.isActive = false
                    stopSelf()
                }
            })
            session.isActive = true
        }
        Log.i(TAG, "created mediaSession active=true")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> MainActivity.instance?.playFromNotification()
            ACTION_PAUSE -> MainActivity.instance?.pauseFromNotification()
            ACTION_NEXT -> MainActivity.instance?.playNextFromQueue("notificationNext")
            ACTION_PREV -> MainActivity.instance?.seekOrPreviousFromNotification(positionMs)
            ACTION_STOP -> {
                MainActivity.instance?.pauseFromNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                mediaSession?.isActive = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE, null -> applyUpdate(intent)
            else -> if (intent?.hasExtra(EXTRA_TITLE) == true || intent?.hasExtra(EXTRA_PLAYING) == true) {
                applyUpdate(intent)
            }
        }
        // Action-only intents still need the FGS notification kept alive.
        if (intent?.action in setOf(ACTION_PLAY, ACTION_PAUSE, ACTION_NEXT, ACTION_PREV)) {
            startInForeground(forceNotification = false)
        } else {
            startInForeground(forceNotification = true)
        }
        return START_STICKY
    }

    private fun applyUpdate(intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra(EXTRA_TITLE)) {
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        }
        if (intent.hasExtra(EXTRA_ARTIST)) {
            artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
        }
        if (intent.hasExtra(EXTRA_VIDEO_ID)) {
            val nextId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
            if (nextId != videoId) {
                videoId = nextId
                artwork = null
                maybeLoadArtwork()
            }
        }
        if (intent.hasExtra(EXTRA_PLAYING)) {
            playing = intent.getBooleanExtra(EXTRA_PLAYING, true)
        }
        if (intent.hasExtra(EXTRA_POSITION_MS)) {
            val incoming = intent.getLongExtra(EXTRA_POSITION_MS, 0L).coerceAtLeast(0L)
            val userSeek = intent.getBooleanExtra(EXTRA_USER_SEEK, false)
            val estimated = if (playing && positionAnchorElapsed > 0L) {
                positionAnchorMs + (SystemClock.elapsedRealtime() - positionAnchorElapsed)
            } else {
                positionMs
            }
            // Ignore backwards jumps from stale gecko/page samples while playing.
            // Large rewinds used to be treated as seeks (≥5s) and jumped the media
            // card ~15–35s on PiP enter — only EXTRA_USER_SEEK may rewind that far.
            val delta = incoming - estimated
            if (!playing || delta >= -1500L || userSeek) {
                if (delta <= -1500L) {
                    Log.i(
                        TAG,
                        "position update rewind delta=${delta}ms incoming=$incoming " +
                            "estimated=$estimated userSeek=$userSeek",
                    )
                }
                positionMs = incoming
                positionAnchorMs = positionMs
                positionAnchorElapsed = SystemClock.elapsedRealtime()
            } else {
                Log.i(
                    TAG,
                    "skip rewind position delta=${delta}ms incoming=$incoming " +
                        "estimated=$estimated",
                )
            }
        }
        if (intent.hasExtra(EXTRA_DURATION_MS)) {
            durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L).coerceAtLeast(0L)
        }
        if (intent.hasExtra(EXTRA_HAS_NEXT)) {
            hasNext = intent.getBooleanExtra(EXTRA_HAS_NEXT, false)
        }
        Log.i(
            TAG,
            "update title=${title.take(40)} artist=${artist.take(40)} id=$videoId " +
                "playing=$playing pos=${positionMs}ms dur=${durationMs}ms hasNext=$hasNext " +
                "notifPerm=${notificationPermissionGranted()}",
        )
        publishMetadata()
        publishPlaybackState()
    }

    private fun startInForeground(forceNotification: Boolean) {
        ensureChannel()
        publishMetadata()
        publishPlaybackState()
        val notification = buildNotification()
        val key = notificationKey()
        val changed = key != lastNotificationKey
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastNotificationKey = key
            Log.i(TAG, "startForeground ok changed=$changed key=$key")
        } catch (error: Exception) {
            Log.e(TAG, "startForeground failed: ${error.message}", error)
        }
        if (forceNotification || changed) {
            // Re-post so OEM media controllers refresh artwork / actions.
            try {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification)
            } catch (error: Exception) {
                Log.w(TAG, "notify failed: ${error.message}")
            }
        }
    }

    private fun notificationKey(): String =
        listOf(title, artist, videoId, playing, hasNext, artwork != null).joinToString("|")

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            pendingFlags(),
        )
        val playPause = if (playing) ACTION_PAUSE else ACTION_PLAY
        val playPauseIcon =
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (playing) R.string.action_pause else R.string.action_play
        val token = mediaSession?.sessionToken
        val compact = if (hasNext) intArrayOf(0, 2) else intArrayOf(0, 1)
        val style = MediaStyle().setShowActionsInCompactView(*compact)
        if (token != null) {
            style.setMediaSession(token)
        } else {
            Log.w(TAG, "buildNotification without session token")
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.ifBlank { getString(R.string.notification_playing) })
            .setContentText(artist.ifBlank { getString(R.string.app_name) })
            .setContentIntent(open)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(playPauseIcon, getString(playPauseLabel), serviceIntent(playPause, 1))
            .addAction(
                android.R.drawable.ic_media_previous,
                getString(R.string.action_previous),
                serviceIntent(ACTION_PREV, 3),
            )
            .setStyle(style)
        if (hasNext) {
            builder.addAction(
                android.R.drawable.ic_media_next,
                getString(R.string.action_next),
                serviceIntent(ACTION_NEXT, 2),
            )
        }
        artwork?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun publishMetadata() {
        val session = mediaSession ?: return
        val meta = MediaMetadataCompat.Builder()
            .putString(
                MediaMetadataCompat.METADATA_KEY_TITLE,
                title.ifBlank { getString(R.string.notification_playing) },
            )
            .putString(
                MediaMetadataCompat.METADATA_KEY_ARTIST,
                artist.ifBlank { getString(R.string.app_name) },
            )
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artist)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
        artwork?.let {
            meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
            meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, it)
            meta.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
        }
        if (videoId.isNotBlank()) {
            meta.putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, videoId)
        }
        session.setMetadata(meta.build())
    }

    private fun publishPlaybackState() {
        val session = mediaSession ?: return
        val estimated = if (playing && positionAnchorElapsed > 0L) {
            positionAnchorMs + (SystemClock.elapsedRealtime() - positionAnchorElapsed)
        } else {
            positionMs
        }.coerceAtLeast(0L).let { pos ->
            if (durationMs > 0L) pos.coerceAtMost(durationMs) else pos
        }
        var actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (hasNext) {
            actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        }
        val state = if (playing) {
            PlaybackStateCompat.STATE_PLAYING
        } else {
            PlaybackStateCompat.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, estimated, if (playing) 1f else 0f, SystemClock.elapsedRealtime())
                .build(),
        )
        if (!session.isActive) {
            session.isActive = true
            Log.i(TAG, "mediaSession re-activated")
        }
    }

    private fun maybeLoadArtwork() {
        val id = videoId
        if (id.isBlank()) return
        ThumbnailLoader.cachedBitmap(id)?.let {
            artwork = it
            publishMetadata()
            try {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
            } catch (_: Exception) {
            }
            Log.i(TAG, "artwork from cache id=$id")
            return
        }
        ThumbnailLoader.loadBitmap(id) { bitmap ->
            if (videoId != id) return@loadBitmap
            if (bitmap == null) {
                Log.i(TAG, "artwork miss id=$id")
                return@loadBitmap
            }
            artwork = bitmap
            publishMetadata()
            try {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
            } catch (_: Exception) {
            }
            Log.i(TAG, "artwork loaded id=$id ${bitmap.width}x${bitmap.height}")
        }
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(this, requestCode, intent, pendingFlags())
    }

    private fun pendingFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java)
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                description = getString(R.string.notification_channel)
            },
        )
    }

    private fun notificationPermissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        Log.i(TAG, "destroyed")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "YouViewMedia"
        const val CHANNEL_ID = "youview_playback"
        const val NOTIFICATION_ID = 42
        const val ACTION_PLAY = "app.youview.PLAY"
        const val ACTION_PAUSE = "app.youview.PAUSE"
        const val ACTION_NEXT = "app.youview.NEXT"
        const val ACTION_PREV = "app.youview.PREV"
        const val ACTION_STOP = "app.youview.STOP"
        const val ACTION_UPDATE = "app.youview.MEDIA_UPDATE"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_VIDEO_ID = "videoId"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_POSITION_MS = "positionMs"
        const val EXTRA_DURATION_MS = "durationMs"
        const val EXTRA_HAS_NEXT = "hasNext"
        /** True when the position update comes from an intentional user scrub. */
        const val EXTRA_USER_SEEK = "userSeek"
    }
}
