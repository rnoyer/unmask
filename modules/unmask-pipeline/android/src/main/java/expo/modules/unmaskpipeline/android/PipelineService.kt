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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import expo.modules.unmaskpipeline.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Foreground service (type camera|microphone, partial wake lock, "Monitoring" notification) that
 * owns the [MonitoringPipeline]. CameraX is bound to this service's lifecycle, so capture keeps
 * running with the screen off. Mode "heartbeat" keeps spike S3's 1 s heartbeat.
 *
 * START_NOT_STICKY: a sticky restart from the background may not open the camera (Android 11+
 * while-in-use rule), so monitoring restarts only from the app.
 */
class PipelineService : LifecycleService() {

  companion object {
    private const val TAG = "UnmaskService"
    private const val CHANNEL_ID = "monitoring"
    private const val NOTIFICATION_ID = 1
    private const val EXTRA_MODE = "mode"
    private const val EXTRA_INTERVAL_MS = "intervalMs"

    /** Called on the service's own thread with (n, sentAt = elapsedRealtime ms). */
    @Volatile var heartbeatListener: ((Int, Long) -> Unit)? = null

    /** Why the last start failed (e.g. missing permission, background start), or null. */
    @Volatile var lastStartError: String? = null

    /** The running pipeline, for the module's bridge calls. */
    @Volatile var pipeline: MonitoringPipeline? = null
      private set

    /** Bridge events; set by the module. */
    @Volatile var events: PipelineEvents? = null

    /** Completed with null when the pipeline runs, or with the error. */
    @Volatile private var startResult: CompletableDeferred<String?>? = null

    /** The last pipeline teardown; a new start waits for it (port 8080, camera, files). */
    @Volatile private var stopping: Job? = null

    fun start(context: Context, intervalMs: Int) {
      val intent = Intent(context, PipelineService::class.java)
        .putExtra(EXTRA_MODE, "heartbeat").putExtra(EXTRA_INTERVAL_MS, intervalMs)
      ContextCompat.startForegroundService(context, intent)
    }

    /** Starts monitoring; the result says whether the pipeline came up (null) or why not. */
    fun startPipeline(context: Context): CompletableDeferred<String?> {
      pipeline?.let { return CompletableDeferred(null) }
      val result = CompletableDeferred<String?>()
      startResult = result
      ContextCompat.startForegroundService(context, Intent(context, PipelineService::class.java).putExtra(EXTRA_MODE, "pipeline"))
      return result
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, PipelineService::class.java))
    }
  }

  private var thread: HandlerThread? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var ownPipeline: MonitoringPipeline? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    try {
      startInForeground()
      lastStartError = null
    } catch (e: Exception) {
      // SecurityException (missing CAMERA/RECORD_AUDIO on API 34+) or
      // ForegroundServiceStartNotAllowedException (background start): fail without crashing the app.
      lastStartError = e.toString()
      startResult?.complete(lastStartError)
      stopSelf()
      return START_NOT_STICKY
    }
    if (wakeLock == null) {
      wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unmask:pipeline")
        .apply { acquire() }
    }
    when (intent?.getStringExtra(EXTRA_MODE)) {
      "pipeline" -> startPipelineInService()
      else -> startHeartbeat((intent?.getIntExtra(EXTRA_INTERVAL_MS, 1000) ?: 1000).toLong())
    }
    return START_NOT_STICKY
  }

  private fun startPipelineInService() {
    if (ownPipeline != null) {
      startResult?.complete(null)
      return
    }
    val p = MonitoringPipeline(applicationContext, this) { events }
    ownPipeline = p
    lifecycleScope.launch {
      try {
        stopping?.join()
        p.start()
        pipeline = p
        startResult?.complete(null)
      } catch (e: Throwable) {
        Log.e(TAG, "pipeline start failed", e)
        ownPipeline = null
        startResult?.complete(e.message ?: e.toString())
        stopSelf()
      }
    }
  }

  private fun startHeartbeat(intervalMs: Long) {
    if (thread != null) return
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

  private fun startInForeground() {
    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Monitoring", NotificationManager.IMPORTANCE_LOW))
    }
    val launch = packageManager.getLaunchIntentForPackage(packageName)?.let {
      android.app.PendingIntent.getActivity(this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
    }
    val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("Monitoring")
      .setContentText("Unmask is watching the camera")
      .setSmallIcon(R.drawable.unmask_monitoring)
      .setContentIntent(launch)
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
    pipeline = null
    ownPipeline?.let { p ->
      ownPipeline = null
      // The service's lifecycle scope is cancelled now; stop on a scope of our own, off the main
      // thread: teardown blocks for seconds (server, clip writer, audio join) (review #2).
      stopping = CoroutineScope(Dispatchers.Default).launch {
        runCatching { p.stop() }.onFailure { Log.e(TAG, "pipeline stop failed", it) }
      }
    }
    wakeLock?.takeIf { it.isHeld }?.release()
    wakeLock = null
    super.onDestroy()
  }
}
