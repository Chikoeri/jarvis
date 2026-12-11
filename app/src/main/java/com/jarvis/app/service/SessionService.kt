package com.jarvis.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import com.jarvis.app.JarvisApp
import com.jarvis.app.R
import com.jarvis.app.accessibility.AccessibilityObserver
import com.jarvis.app.accessibility.JarvisAccessibilityService
import com.jarvis.app.accessibility.ScreenCapture
import com.jarvis.app.ui.MainActivity
import com.jarvis.core.action.ActionExecutor
import com.jarvis.core.voice.VoiceSession

/**
 * The voice session's foreground service (types microphone + mediaProjection). It exists only while
 * a session runs: started on demand by the main screen, the assistant sheet or the Quick Settings
 * tile, and stopped when the session ends (goodbye, 20 s silence, or stop). START_NOT_STICKY: it is
 * never restarted by the system and never started at boot.
 */
class SessionService : Service(), SessionControls {

    companion object {
        private const val CHANNEL = "jarvis_session"
        private const val NOTIFICATION_ID = 41
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val ACTION_END = "com.jarvis.app.END_SESSION"

        fun start(context: Context, projectionResultCode: Int, projectionData: Intent?) {
            val i = Intent(context, SessionService::class.java)
                .putExtra(EXTRA_RESULT_CODE, projectionResultCode)
                .putExtra(EXTRA_RESULT_DATA, projectionData)
            context.startForegroundService(i)
        }

        fun end(context: Context) {
            context.startService(Intent(context, SessionService::class.java).setAction(ACTION_END))
        }
    }

    private var session: VoiceSession? = null
    private var capture: ScreenCapture? = null
    private var bubble: OverlayBubble? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            endSession()
            return START_NOT_STICKY
        }
        if (session != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        val withProjection = resultCode == Activity.RESULT_OK && data != null
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            (if (withProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        startForeground(NOTIFICATION_ID, notification(), types)

        if (withProjection) {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val projection = mpm.getMediaProjection(resultCode, data!!)
            val dm = resources.displayMetrics
            capture = projection?.let { ScreenCapture(it, dm.widthPixels, dm.heightPixels, dm.densityDpi) }
        }

        val app = application as JarvisApp
        val observer = AccessibilityObserver { capture }
        val s = VoiceSession(
            brainFactory = app.brains,
            brainConfig = app.settings::brainConfig,
            voiceConfig = app.settings::voiceConfig,
            observer = observer,
            runnerFactory = { speaker, mic ->
                ActionExecutor(this, { JarvisAccessibilityService.instance }, app.root, speaker, observer, mic)
            },
            root = app.root,
            ui = SessionBus,
        )
        session = s
        SessionBus.amplitudeSource = { s.playbackAmplitude() }
        SessionBus.controls = this
        SessionBus.setActive(true)
        bubble = OverlayBubble(this).also { it.attach() }
        s.start()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.session_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val end = PendingIntent.getService(this, 1, Intent(this, SessionService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.session_notification))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", end).build())
            .setOngoing(true)
            .build()
    }

    override fun cancelTask() {
        session?.cancelTask()
    }

    override fun endSession() {
        session?.stop() ?: onSessionEnded()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onSessionEnded() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            main.post { onSessionEnded() }
            return
        }
        bubble?.detach(); bubble = null
        capture?.release(); capture = null
        session = null
        SessionBus.controls = null
        SessionBus.amplitudeSource = { 0f }
        SessionBus.setActive(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        session?.stop()
        bubble?.detach()
        capture?.release()
        SessionBus.setActive(false)
        super.onDestroy()
    }
}
