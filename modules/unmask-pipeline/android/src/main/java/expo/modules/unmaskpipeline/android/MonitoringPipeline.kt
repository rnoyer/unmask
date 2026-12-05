package expo.modules.unmaskpipeline.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.lifecycle.LifecycleOwner
import expo.modules.unmaskpipeline.android.media.ClipRecorder
import expo.modules.unmaskpipeline.core.clips.ClipFiles
import expo.modules.unmaskpipeline.core.clips.ClipInfo
import expo.modules.unmaskpipeline.core.detect.Detection
import expo.modules.unmaskpipeline.core.detect.RateLimiter
import expo.modules.unmaskpipeline.core.detect.yuv420ToNv21
import expo.modules.unmaskpipeline.core.http.ClipStore
import expo.modules.unmaskpipeline.core.http.LiveFeed
import expo.modules.unmaskpipeline.core.http.PreviewSource
import expo.modules.unmaskpipeline.core.http.StatusProvider
import expo.modules.unmaskpipeline.core.http.startServer
import expo.modules.unmaskpipeline.core.http.unmaskModule
import expo.modules.unmaskpipeline.core.pipeline.CameraDescription
import expo.modules.unmaskpipeline.core.pipeline.JsSettingsGateway
import expo.modules.unmaskpipeline.core.pipeline.NativeSettings
import expo.modules.unmaskpipeline.core.pipeline.PipelineStatus
import expo.modules.unmaskpipeline.core.pipeline.camerasJson
import expo.modules.unmaskpipeline.core.pipeline.parseNativeSettings
import expo.modules.unmaskpipeline.core.pipeline.resolveCameraId
import io.ktor.server.engine.EmbeddedServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Events for the JS bridge (the module forwards them with sendEvent). */
interface PipelineEvents {
  fun onDetections(event: Map<String, Any>)

  fun onStatus(statusJson: String)

  fun onSettingsRequest(requestId: String, patchJson: String)
}

/**
 * The monitoring pipeline (spec §6.1), owned by [PipelineService]: camera + 5 Hz detection,
 * encoders + pre-roll ring + clip files, LAN server on :8080, status every 2 s.
 * Clip decisions come from JS (`startClip`/`finishClip`), which runs the event engine.
 */
class MonitoringPipeline(
  private val context: Context,
  private val owner: LifecycleOwner,
  private val events: () -> PipelineEvents?,
) {
  private val scope = CoroutineScope(
    SupervisorJob() + Dispatchers.Default +
      CoroutineExceptionHandler { _, e -> Log.e(TAG, "pipeline control failed", e) },
  )
  /** Serialises encoder on/off and camera switches (review #3: concurrent toggles raced). */
  private val control = Mutex()
  private val store = SettingsStore(context)
  @Volatile private var settings: NativeSettings = parseNativeSettings(store.get())
  private val limiter = RateLimiter(settings.inferenceRate)

  /** Detector + analysis run on this one thread (LiteRT GPU thread affinity). */
  private val analysisExecutor = Executors.newSingleThreadExecutor { Thread(it, "UnmaskAnalysis") }
  private val analysisDispatcher = analysisExecutor.asCoroutineDispatcher()
  private var detector: LiteRtDetector? = null

  private val clipFiles = ClipFiles(File(context.filesDir, "clips"))
  private lateinit var camera: CameraPipeline
  private lateinit var recorder: ClipRecorder
  private val audio = AudioPipeline(onFormat = { recorder.onAudioFormat(it) }, onSample = { recorder.onSample(it) })
  private var audioRunning = false
  private var server: EmbeddedServer<*, *>? = null

  val gateway = JsSettingsGateway(
    timeoutMs = 2000,
    current = { store.get() ?: "{}" },
    emit = { id, patch -> events()?.onSettingsRequest(id, patch) },
  )

  private val previewFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  private val liveFlow = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  private var lastPreviewMs = 0L

  @Volatile private var state = "stopped"
  @Volatile private var error: String? = null
  // The JS engine runner starts idle with each pipeline and reports only changes.
  @Volatile private var phase: String? = "idle"
  private val startedAtMs = SystemClock.elapsedRealtime()
  @Volatile private var inferenceMsEma = 0.0
  private val frameTimes = ArrayDeque<Long>() // written on the analysis thread; guarded by itself

  suspend fun start() {
    try {
      state = "starting"
      withContext(analysisDispatcher) { detector = LiteRtDetector.create(context) }
      val orphans = clipFiles.deleteOrphanParts()
      if (orphans > 0) Log.i(TAG, "deleted $orphans unfinished clip file(s) from a previous run")
      camera = newCamera()
      recorder = ClipRecorder(
        clipFiles,
        requestKeyframe = { camera.requestKeyframe() },
        orientationDegrees = { camera.videoRotationDegrees },
        onKept = ::clipKept,
      )
      camera.start()
      control.withLock { applyEncodersLocked() }
      server = startServer(8080) { unmaskModule(statusProvider, gateway, clipStore, previewSource, liveFeed, AssetDashboard(context.assets)) }
      state = "running"
      // Re-review #5: a cameraId change that landed during start was skipped; apply it now.
      scope.launch { control.withLock { switchCameraLocked() } }
      scope.launch { statusLoop() }
      Log.i(TAG, "started: model ${detector?.info?.file} on ${detector?.accelerator}, camera $activeCameraId")
    } catch (e: Throwable) {
      state = "error"
      error = e.message ?: e.toString()
      stop()
      throw e
    }
  }

  private fun wantedCameraId(): String {
    val ids = cameras.map { it.id }
    val cameraId = resolveCameraId(settings.cameraId, ids, defaultCameraId(cameras))
    if (settings.cameraId != null && settings.cameraId != cameraId) {
      Log.w(TAG, "camera ${settings.cameraId} not available (have $ids): using $cameraId")
    }
    return cameraId
  }

  private fun newCamera(cameraId: String = wantedCameraId()): CameraPipeline {
    activeCameraId = cameraId
    return CameraPipeline(
      context, owner, cameraId, analysisExecutor, ::analyze,
      onVideoFormat = { recorder.onVideoFormat(it) },
      onVideoSample = { recorder.onSample(it) },
    )
  }

  /**
   * Rebinds to the camera the settings name, inside the running service (review #1: a service
   * restart from the background may not get the camera back on Android 11+). A recording clip is
   * kept as "stopped"; JS resets its engine at the same time.
   */
  private suspend fun switchCameraLocked() {
    if (state != "running") return
    val wanted = wantedCameraId()
    val previous = activeCameraId ?: return
    // A camera that failed is not retried on every settings change, only after cameraId changes.
    if (wanted == previous) {
      // Back on the camera in use after a fallback (cameraId changed since): the warning is stale.
      if (failedCameraId == null) error = null
      return
    }
    if (wanted == failedCameraId) return
    Log.i(TAG, "switching camera $previous → $wanted")
    recorder.resetForNewCamera()
    runCatching { camera.stop() }
    try {
      camera = newCamera(wanted)
      camera.start()
      error = null
    } catch (e: Exception) {
      // A Stop during a switch is not a camera failure; a CancellationException from the camera code
      // itself (job still active) is.
      if (e is CancellationException) currentCoroutineContext().ensureActive()
      // Never leave a "running" pipeline without a camera: go back to the previous one.
      Log.e(TAG, "camera $wanted failed to start; back to $previous", e)
      failedCameraId = wanted
      runCatching { camera.stop() }
      try {
        camera = newCamera(previous)
        camera.start()
        error = "camera $wanted failed, using $previous: ${e.message ?: e}"
      } catch (e2: Exception) {
        if (e2 is CancellationException) currentCoroutineContext().ensureActive()
        Log.e(TAG, "camera $previous failed to restart", e2)
        state = "error"
        error = "camera failed: ${e2.message ?: e2}"
        return
      }
    }
    applyEncodersLocked()
  }

  /** Blocking teardown: call off the main thread (review #2). */
  suspend fun stop() {
    if (state != "error") state = "stopped"
    scope.cancel()
    runCatching { server?.stop(500, 1000) }
    server = null
    control.withLock {
      if (::recorder.isInitialized) runCatching { recorder.shutdown() }
      if (::camera.isInitialized) runCatching { camera.stop() }
      if (audioRunning) runCatching { audio.stop() }
      audioRunning = false
    }
    // Close the model on the thread that created it, after the last analysis call.
    runCatching { withContext(analysisDispatcher) { detector?.close(); detector = null } }
    analysisExecutor.shutdown()
    analysisExecutor.awaitTermination(3, TimeUnit.SECONDS)
  }

  // ---- bridge ----

  fun startClip(includePreRoll: Boolean) {
    recorder.startClip(includePreRoll)
    scope.launch { control.withLock { applyEncodersLocked() } }
  }

  fun finishClip(keep: Boolean, reason: String) {
    recorder.finishClip(keep, reason)
    scope.launch { control.withLock { applyEncodersLocked() } }
  }

  /** JS has validated and persisted-on-request: persist and apply. */
  fun applySettingsJson(json: String) {
    store.put(json)
    val next = parseNativeSettings(json)
    if (next.cameraId != settings.cameraId) failedCameraId = null
    settings = next
    limiter.targetHz = settings.inferenceRate
    scope.launch {
      control.withLock {
        switchCameraLocked()
        applyEncodersLocked()
      }
    }
  }

  fun reportEnginePhase(newPhase: String, t: Long) {
    phase = newPhase
    liveFlow.tryEmit(JSONObject().put("type", "engine").put("t", t).put("phase", newPhase).toString())
  }

  fun statusJson(): String = currentStatus().toJson()

  // ---- internals ----

  /** Encoders run while pre-roll is enabled or a clip is recording. Hold [control]. */
  private suspend fun applyEncodersLocked() {
    if (!::recorder.isInitialized) return
    val s = settings
    recorder.setPreRoll(s.preRollEnabled, s.preRollMs)
    val need = s.preRollEnabled || recorder.isRecording
    camera.setVideoEncoding(need)
    if (need && !audioRunning) {
      audio.start()
      audioRunning = true
    } else if (!need && audioRunning) {
      withContext(Dispatchers.IO) { audio.stop() }
      audioRunning = false
    }
  }

  private fun analyze(image: ImageProxy) {
    val now = SystemClock.elapsedRealtime()
    synchronized(frameTimes) {
      frameTimes.addLast(now)
      while (frameTimes.isNotEmpty() && now - frameTimes.first() > 2000) frameTimes.removeFirst()
    }
    maybePreview(image, now)
    if (!limiter.shouldRun(now)) return
    val d = detector ?: return
    try {
      val r = d.detect(image, settings.minScore)
      inferenceMsEma = if (inferenceMsEma == 0.0) r.inferenceMs else inferenceMsEma * 0.9 + r.inferenceMs * 0.1
      publishDetections(now, r.frameWidth, r.frameHeight, r.detections)
    } catch (e: Exception) {
      Log.e(TAG, "detection failed", e)
    }
  }

  private fun publishDetections(t: Long, w: Int, h: Int, detections: List<Detection>) {
    events()?.onDetections(
      mapOf(
        "t" to t, "frameWidth" to w, "frameHeight" to h,
        "detections" to detections.map {
          mapOf("cls" to it.cls, "score" to it.score.toDouble(), "x1" to it.box.x1.toDouble(),
            "y1" to it.box.y1.toDouble(), "x2" to it.box.x2.toDouble(), "y2" to it.box.y2.toDouble())
        },
      ),
    )
    if (liveFlow.subscriptionCount.value > 0) {
      val list = JSONArray(detections.map {
        JSONObject().put("cls", it.cls).put("score", it.score.toDouble()).put(
          "box",
          JSONObject().put("x1", it.box.x1.toDouble()).put("y1", it.box.y1.toDouble())
            .put("x2", it.box.x2.toDouble()).put("y2", it.box.y2.toDouble()),
        )
      })
      liveFlow.tryEmit(
        JSONObject().put("type", "detections").put("t", t).put("frameWidth", w).put("frameHeight", h)
          .put("detections", list).toString(),
      )
    }
  }

  /** 3 fps JPEG (quality 70), only while an MJPEG client is connected. */
  private fun maybePreview(image: ImageProxy, now: Long) {
    if (previewFlow.subscriptionCount.value == 0 || now - lastPreviewMs < 333) return
    lastPreviewMs = now
    try {
      val (y, u, v) = image.planes
      val (w, h, nv21) = yuv420ToNv21(
        y.buffer, u.buffer, v.buffer, image.width, image.height,
        y.rowStride, u.rowStride, u.pixelStride, image.imageInfo.rotationDegrees,
      )
      val out = ByteArrayOutputStream()
      YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 70, out)
      previewFlow.tryEmit(out.toByteArray())
    } catch (e: Exception) {
      Log.w(TAG, "preview frame failed", e)
    }
  }

  private suspend fun statusLoop() {
    while (scope.isActive) {
      val json = statusJson()
      events()?.onStatus(json)
      liveFlow.tryEmit(JSONObject(json).put("type", "status").toString())
      delay(2000)
    }
  }

  private fun currentStatus(): PipelineStatus {
    val free = runCatching { StatFs(clipFiles.dir.absolutePath).availableBytes }.getOrDefault(0L)
    val times = synchronized(frameTimes) { frameTimes.toList() }
    val fps = if (times.size >= 2) (times.size - 1) * 1000.0 / (times.last() - times.first()).coerceAtLeast(1) else 0.0
    // §6.3.1 states are stopped|running|error: "starting" shows as stopped; phase only while running.
    val shown = if (state == "starting") "stopped" else state
    return PipelineStatus(
      state = shown, phase = if (shown == "running") phase else null, fps = fps, inferenceMs = inferenceMsEma,
      batteryTempC = batteryTempC(), thermalStatus = thermalStatus(), freeBytes = free,
      storageWarning = free < (1L shl 30),
      preRollActive = ::recorder.isInitialized && recorder.preRollActive && ::camera.isInitialized && camera.isEncoding,
      uptimeS = (SystemClock.elapsedRealtime() - startedAtMs) / 1000, error = error,
    )
  }

  private fun clipKept(info: ClipInfo) {
    Log.i(TAG, "clip kept ${info.id} ${info.durationMs} ms ${info.sizeBytes} B (${info.reason})")
  }

  private fun batteryTempC(): Double? {
    val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val t = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    return if (t == Int.MIN_VALUE) null else t / 10.0
  }

  private fun thermalStatus(): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
    } else {
      null
    }

  private val cameras: List<CameraDescription> by lazy { listCameras(context) }
  @Volatile private var activeCameraId: String? = null
  /** The resolved camera id whose switch failed; cleared when the cameraId setting changes. */
  @Volatile private var failedCameraId: String? = null

  private val statusProvider = object : StatusProvider {
    override fun statusJson() = this@MonitoringPipeline.statusJson()
    override fun camerasJson() =
      camerasJson(cameras, defaultCameraId(cameras), activeCameraId.takeIf { state == "running" })
  }
  private val clipStore = object : ClipStore {
    override fun list() = clipFiles.list()
    override fun file(id: String) = clipFiles.file(id)
    override fun thumbnail(id: String) = clipFiles.thumbnail(id)
    override fun delete(id: String) = if (::recorder.isInitialized && recorder.activeId == id) false else clipFiles.delete(id)
  }
  private val previewSource = object : PreviewSource {
    override val frames = previewFlow
  }
  private val liveFeed = object : LiveFeed {
    override val messages = liveFlow
  }

  private companion object {
    const val TAG = "UnmaskPipeline"
  }
}
