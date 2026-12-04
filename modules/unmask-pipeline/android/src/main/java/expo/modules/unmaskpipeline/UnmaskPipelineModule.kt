package expo.modules.unmaskpipeline

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import expo.modules.interfaces.permissions.Permissions
import expo.modules.interfaces.permissions.PermissionsStatus
import expo.modules.kotlin.Promise
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.unmaskpipeline.android.PipelineEvents
import expo.modules.unmaskpipeline.android.PipelineService
import expo.modules.unmaskpipeline.android.SettingsStore
import expo.modules.unmaskpipeline.core.pipeline.PipelineStatus
import kotlinx.coroutines.withTimeoutOrNull
import expo.modules.unmaskpipeline.android.readDeviceInfo
import expo.modules.unmaskpipeline.android.spike.CameraSpike
import expo.modules.unmaskpipeline.android.spike.InferenceBenchmark
import expo.modules.unmaskpipeline.android.spike.SoakSpike
import expo.modules.unmaskpipeline.core.HeartbeatTracker
import expo.modules.unmaskpipeline.core.media.SampleRingBuffer

class UnmaskPipelineModule : Module() {
  private var inference: InferenceBenchmark? = null

  private fun benchmark(): InferenceBenchmark =
    inference ?: InferenceBenchmark(appContext.reactContext ?: throw Exceptions.ReactContextLost()).also { inference = it }

  private val capturePermissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

  /** Camera + mic, plus notifications on API 33+ (the foreground service's notification). */
  private val requestedPermissions =
    if (Build.VERSION.SDK_INT >= 33) capturePermissions + Manifest.permission.POST_NOTIFICATIONS else capturePermissions

  private var heartbeats: HeartbeatTracker? = null
  private var soak: SoakSpike? = null

  /** Context + activity for camera spikes; throws if camera/mic permissions are missing. */
  private fun captureContext(): Pair<android.content.Context, LifecycleOwner> {
    val context = appContext.reactContext ?: throw Exceptions.ReactContextLost()
    val missing = capturePermissions.filter {
      ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }
    if (missing.isNotEmpty()) throw CodedException("ERR_PERMISSIONS", "Missing permissions: $missing", null)
    val owner = appContext.currentActivity as? LifecycleOwner
      ?: throw CodedException("ERR_NO_ACTIVITY", "No current activity to bind the camera to", null)
    return context to owner
  }

  private fun runningPipeline() =
    PipelineService.pipeline ?: throw CodedException("ERR_NOT_RUNNING", "Monitoring is not running", null)

  private val pipelineEvents = object : PipelineEvents {
    override fun onDetections(event: Map<String, Any>) = sendEvent("onDetections", event)
    override fun onStatus(statusJson: String) {
      val o = org.json.JSONObject(statusJson)
      sendEvent("onStatus", o.keys().asSequence().associateWith { k -> o.get(k).takeIf { it != org.json.JSONObject.NULL } })
    }
    override fun onSettingsRequest(requestId: String, patchJson: String) =
      sendEvent("onSettingsRequest", mapOf("requestId" to requestId, "patchJson" to patchJson))
  }

  override fun definition() = ModuleDefinition {
    Name("UnmaskPipeline")

    Events("onHeartbeat", "onDetections", "onStatus", "onSettingsRequest")

    // ---- Monitoring pipeline (native plan Task 11; spec §6.1 bridge) ----

    // Camera + mic decide `granted`; notifications (API 33+) are asked for but optional.
    AsyncFunction("requestPermissions") { promise: Promise ->
      val permissions = appContext.permissions ?: throw CodedException("ERR_PERMISSIONS", "Permissions module unavailable", null)
      permissions.askForPermissions({ result ->
        val granted = capturePermissions.all { result[it]?.status == PermissionsStatus.GRANTED }
        promise.resolve(mapOf("granted" to granted))
      }, *requestedPermissions)
    }

    AsyncFunction("start") Coroutine { ->
      val (context, _) = captureContext()
      PipelineService.events = pipelineEvents
      // Completes with null on success; GPU model init alone takes ~3 s on the A50.
      val outcome = withTimeoutOrNull(20_000) { Result.success(PipelineService.startPipeline(context).await()) }
      val error = if (outcome == null) "pipeline did not start within 20 s" else outcome.getOrNull()
      if (error != null) throw CodedException("ERR_PIPELINE_START", error, null)
    }

    AsyncFunction("stop") { ->
      val context = appContext.reactContext ?: throw Exceptions.ReactContextLost()
      PipelineService.stop(context)
    }

    Function("startClip") { includePreRoll: Boolean ->
      runningPipeline().startClip(includePreRoll)
    }

    Function("finishClip") { keep: Boolean, reason: String ->
      runningPipeline().finishClip(keep, reason)
    }

    Function("getSettingsJson") {
      SettingsStore(appContext.reactContext ?: throw Exceptions.ReactContextLost()).get()
    }

    // Already validated by JS: persist, and apply if monitoring runs.
    Function("applySettingsJson") { json: String ->
      val pipeline = PipelineService.pipeline
      if (pipeline != null) {
        pipeline.applySettingsJson(json)
      } else {
        SettingsStore(appContext.reactContext ?: throw Exceptions.ReactContextLost()).put(json)
      }
    }

    Function("resolveSettingsRequest") { requestId: String, responseJson: String ->
      PipelineService.pipeline?.gateway?.resolve(requestId, responseJson)
    }

    Function("reportEnginePhase") { phase: String, t: Double ->
      PipelineService.pipeline?.reportEnginePhase(phase, t.toLong())
    }

    Function("getStatusJson") {
      PipelineService.pipeline?.statusJson() ?: PipelineStatus(
        state = "stopped", phase = null, fps = 0.0, inferenceMs = 0.0, batteryTempC = null, thermalStatus = null,
        freeBytes = 0, storageWarning = false, preRollActive = false, uptimeS = 0, error = PipelineService.lastStartError,
      ).toJson()
    }

    AsyncFunction("probeCameras") {
      expo.modules.unmaskpipeline.android.spike.probeCameras(
        appContext.reactContext ?: throw Exceptions.ReactContextLost(), listOf("20", "23", "50", "52"),
      )
    }

    Function("getDeviceInfo") {
      readDeviceInfo(appContext.reactContext ?: throw Exceptions.ReactContextLost())
    }

    AsyncFunction("requestCapturePermissionsAsync") { promise: Promise ->
      Permissions.askForPermissionsWithPermissionsManager(appContext.permissions, promise, *requestedPermissions)
    }

    AsyncFunction("runCameraSpike") Coroutine { durationS: Int ->
      val (context, owner) = captureContext()
      CameraSpike(context, owner).run(durationS).toMap()
    }

    // Native plan Task 8 Step 5: S1 capture through SampleRingBuffer → rebase → Mp4ClipWriter.
    AsyncFunction("runRingClipSpike") Coroutine { durationS: Int, ringS: Int ->
      val (context, owner) = captureContext()
      val ring = SampleRingBuffer(ringS * 1_000_000L)
      CameraSpike(context, owner).run(durationS, CameraSpike.Options(mux = false, ring = ring)).toMap()
    }

    // Spike S4: camera + 5 Hz inference, encoders on (output discarded) or off.
    AsyncFunction("startSoak") Coroutine { encodersAlwaysOn: Boolean, model: String, accelerator: String, inputSize: Int ->
      if (soak != null) throw CodedException("ERR_SOAK_RUNNING", "A soak is already running", null)
      val (context, owner) = captureContext()
      val spike = SoakSpike(context, owner, encodersAlwaysOn, model, accelerator, inputSize)
      spike.start()
      soak = spike
    }

    AsyncFunction("stopSoak") Coroutine { ->
      val spike = soak ?: throw CodedException("ERR_SOAK_NOT_RUNNING", "No soak is running", null)
      soak = null
      spike.stop()
    }

    // Spike S2. Files are read from <external files>/models/ (adb push).
    AsyncFunction("runInferenceBenchmark") { file: String, accelerator: String, inputSize: Int, runs: Int ->
      benchmark().benchmark(file, accelerator, inputSize, runs)
    }

    Function("startSustainedInference") { file: String, accelerator: String, inputSize: Int, hz: Int ->
      benchmark().startSustained(file, accelerator, inputSize, hz)
    }

    Function("stopSustainedInference") {
      benchmark().stopSustained()
    }

    // Spike S3: the foreground service emits onHeartbeat; JS acks from the listener.
    Function("startHeartbeat") { intervalMs: Int ->
      // A camera|microphone foreground service throws on API 34+ without these permissions.
      val (context, _) = captureContext()
      val tracker = HeartbeatTracker()
      heartbeats = tracker
      PipelineService.heartbeatListener = { n, sentAt ->
        tracker.sent(n, sentAt)
        sendEvent("onHeartbeat", mapOf("n" to n, "sentAt" to sentAt))
      }
      PipelineService.start(context, intervalMs)
    }

    Function("ackHeartbeat") { n: Int ->
      heartbeats?.ack(n, SystemClock.elapsedRealtime())
    }

    Function("stopHeartbeat") {
      val context = appContext.reactContext ?: throw Exceptions.ReactContextLost()
      PipelineService.heartbeatListener = null
      PipelineService.stop(context)
      val summary = heartbeats?.summary() ?: HeartbeatTracker.Summary(0, 0, 0)
      mapOf(
        "sent" to summary.sent, "acked" to summary.acked, "maxLatencyMs" to summary.maxLatencyMs,
        "serviceError" to PipelineService.lastStartError,
      )
    }

    // JS reload or app teardown: release everything a spike left running. The new module instance
    // starts with no handles, so anything not stopped here would keep the camera, mic or model
    // busy with no way to stop it. Decision: the service does not outlive the module (Task 11
    // revisits this for real monitoring).
    OnDestroy {
      PipelineService.events = null
      PipelineService.heartbeatListener = null
      appContext.reactContext?.let { PipelineService.stop(it) }
      inference?.shutdown()
      soak?.let { spike ->
        soak = null
        CoroutineScope(Dispatchers.Default).launch { runCatching { spike.stop() } }
      }
    }
  }
}
