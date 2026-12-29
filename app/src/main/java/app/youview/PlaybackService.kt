package app.youview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle

class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> MainActivity.instance?.playFromNotification()
            ACTION_PAUSE -> MainActivity.instance?.pauseFromNotification()
            ACTION_NEXT -> MainActivity.instance?.playNextFromQueue()
            ACTION_STOP -> {
                MainActivity.instance?.pauseFromNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startInForeground(intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.notification_playing), intent?.getBooleanExtra(EXTRA_PLAYING, true) ?: true)
        return START_STICKY
    }

    private fun startInForeground(title: String, playing: Boolean) {
        ensureChannel()
        val notification = buildNotification(title, playing)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(title: String, playing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            pendingFlags(),
        )
        val playPause = if (playing) ACTION_PAUSE else ACTION_PLAY
        val playPauseIcon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (playing) R.string.action_pause else R.string.action_play
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(getString(R.string.app_name))
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(playPauseIcon, getString(playPauseLabel), serviceIntent(playPause, 1))
            .addAction(android.R.drawable.ic_media_next, getString(R.string.action_next), serviceIntent(ACTION_NEXT, 2))
            .setStyle(MediaStyle().setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(this, requestCode, intent, pendingFlags())
    }

    private fun pendingFlags(): Int {
        return PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        const val CHANNEL_ID = "youview_playback"
        const val NOTIFICATION_ID = 42
        const val ACTION_PLAY = "app.youview.PLAY"
        const val ACTION_PAUSE = "app.youview.PAUSE"
        const val ACTION_NEXT = "app.youview.NEXT"
        const val ACTION_STOP = "app.youview.STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PLAYING = "playing"
    }
}
