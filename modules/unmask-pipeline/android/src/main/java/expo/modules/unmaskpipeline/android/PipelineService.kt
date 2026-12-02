package expo.modules.unmaskpipeline.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService

/**
 * Foreground service that keeps the process alive while monitoring (camera + microphone type,
 * partial wake lock). First version (native plan Task 4): it only emits heartbeats for spike S3.
 */
class PipelineService : LifecycleService() {

  companion object {
    private const val CHANNEL_ID = "monitoring"
    private const val NOTIFICATION_ID = 1
    private const val EXTRA_INTERVAL_MS = "intervalMs"

    /** Called on the service's own thread with (n, sentAt = elapsedRealtime ms). */
    @Volatile var heartbeatListener: ((Int, Long) -> Unit)? = null

    /** Why the last start failed (e.g. missing permission, background start), or null. */
    @Volatile var lastStartError: String? = null

    fun start(context: Context, intervalMs: Int) {
      val intent = Intent(context, PipelineService::class.java).putExtra(EXTRA_INTERVAL_MS, intervalMs)
      ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, PipelineService::class.java))
    }
  }

  private var thread: HandlerThread? = null
  private var wakeLock: PowerManager.WakeLock? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    try {
      startInForeground()
      lastStartError = null
    } catch (e: Exception) {
      // SecurityException (missing CAMERA/RECORD_AUDIO on API 34+) or
      // ForegroundServiceStartNotAllowedException (background start): fail without crashing the app.
      lastStartError = e.toString()
      stopSelf()
      return START_NOT_STICKY
    }
    if (thread == null) {
      val intervalMs = (intent?.getIntExtra(EXTRA_INTERVAL_MS, 1000) ?: 1000).toLong()
      wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unmask:pipeline")
        .apply { acquire() }
      val t = HandlerThread("UnmaskHeartbeat").apply { start() }
      thread = t
      val handler = Handler(t.looper)
      var n = 0
      handler.post(object : Runnable {
        override fun run() {
          n++
          heartbeatListener?.invoke(n, SystemClock.elapsedRealtime())
          handler.postDelayed(this, intervalMs)
        }
      })
    }
    return START_NOT_STICKY
  }

  private fun startInForeground() {
    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Monitoring", NotificationManager.IMPORTANCE_LOW),
      )
    }
    val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("Unmask is monitoring")
      .setSmallIcon(applicationInfo.icon)
      .setOngoing(true)
      .build()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        NOTIFICATION_ID, notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  override fun onBind(intent: Intent): IBinder? {
    super.onBind(intent)
    return null
  }

  override fun onDestroy() {
    thread?.quitSafely()
    thread = null
    wakeLock?.takeIf { it.isHeld }?.release()
    wakeLock = null
    super.onDestroy()
  }
}
