package expo.modules.unmaskpipeline.android

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExtendableBuilder
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import expo.modules.unmaskpipeline.core.media.EncodedSample
import expo.modules.unmaskpipeline.core.media.Track
import expo.modules.unmaskpipeline.core.media.ptsAreBoottime
import expo.modules.unmaskpipeline.core.media.videoPtsToMonotonicUs
import java.util.concurrent.ExecutorService
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * CameraX on the chosen camera (Settings.cameraId), bound to the **service's** lifecycle (capture continues with the
 * screen off). Two streams (spec §6.1): ImageAnalysis YUV 640×480, always on, delivered on
 * [analysisExecutor]; and Preview 1280×720, whose surface is the H.264 encoder's input. The
 * encoder runs only while [setVideoEncoding] is on (pre-roll enabled, or a clip recording).
 *
 * Video pts are moved onto the shared monotonic media clock. A sync frame is requested every
 * second: on the emulator the encoder's I-frame interval behaved as a frame count (S1 finding).
 */
class CameraPipeline(
  private val context: Context,
  private val owner: LifecycleOwner,
  /** Camera2 id to bind (resolved from the setting by the caller). */
  private val cameraId: String,
  private val analysisExecutor: ExecutorService,
  private val analyzer: (ImageProxy) -> Unit,
  private val onVideoFormat: (MediaFormat) -> Unit,
  private val onVideoSample: (EncodedSample) -> Unit,
) {
  private var provider: ProcessCameraProvider? = null

  @OptIn(ExperimentalCamera2Interop::class)
  private val selector = CameraSelector.Builder()
    .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == cameraId } }
    .build()
  private var preview: Preview? = null
  @Volatile private var encoder: MediaCodec? = null
  private var encoderThread: HandlerThread? = null
  private var encoderHandler: Handler? = null
  /** Detected from the first frame of each encoder session (see [ptsAreBoottime]). */
  @Volatile private var cameraUsesBoottime: Boolean? = null
  private var bootMinusMonoUs = 0L
  private var timestampSourceRealtime = false

  /** Display rotation of the video (CameraX transformation info), for the MP4 orientation tag. */
  @Volatile var videoRotationDegrees = 0
    private set

  val isEncoding: Boolean get() = encoder != null

  suspend fun start() = withContext(Dispatchers.Main) {
    val p = awaitProvider()
    provider = p
    val analysis = ImageAnalysis.Builder()
      .setResolutionSelector(
        ResolutionSelector.Builder()
          .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
          .build(),
      )
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
      .also(::continuousVideoFocus)
      .build()
    analysis.setAnalyzer(analysisExecutor) { image ->
      try {
        analyzer(image)
      } finally {
        image.close()
      }
    }
    p.unbindAll()
    val camera = p.bindToLifecycle(owner, selector, analysis)
    timestampSourceRealtime = timestampSourceIsRealtime(camera.cameraInfo)
  }

  /** Starts/stops the video encoder by binding/unbinding the Preview use case (main thread). */
  suspend fun setVideoEncoding(on: Boolean) = withContext(Dispatchers.Main) {
    val p = provider ?: return@withContext
    if (on && preview == null) {
      val thread = HandlerThread("UnmaskVideo").apply { start() }
      encoderThread = thread
      val handler = Handler(thread.looper)
      encoderHandler = handler
      val pv = Preview.Builder()
        .setResolutionSelector(
          ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build(),
        )
        .also(::continuousVideoFocus)
        .build()
      pv.setSurfaceProvider(ContextCompat.getMainExecutor(context)) { request ->
        if (encoder != null) {
          request.willNotProvideSurface()
          return@setSurfaceProvider
        }
        request.setTransformationInfoListener(ContextCompat.getMainExecutor(context)) { videoRotationDegrees = it.rotationDegrees }
        val codec = createVideoEncoder(request.resolution, handler)
        val surface: Surface = codec.createInputSurface()
        codec.start()
        cameraUsesBoottime = null
        encoder = codec
        val ticker = syncFrameTicker(codec, handler)
        handler.post(ticker)
        request.provideSurface(surface, ContextCompat.getMainExecutor(context)) {
          // The camera no longer draws into the surface: finish and release this encoder.
          releaseEncoder(codec, surface, thread, handler, ticker)
        }
      }
      preview = pv
      p.bindToLifecycle(owner, selector, pv)
    } else if (!on && preview != null) {
      p.unbind(preview)
      preview = null
      // The old encoder is released when the camera lets go of its surface (async); free the slot
      // now so an immediate re-enable gets a new encoder instead of willNotProvideSurface().
      encoder = null
    }
  }

  /** Asks for a keyframe now (a clip without pre-roll starts on the next one). */
  fun requestKeyframe() {
    val codec = encoder ?: return
    encoderHandler?.post {
      runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }
  }

  /** A keyframe every 1 s for one encoder session; stops when [codec] is no longer current (re-review #4). */
  private fun syncFrameTicker(codec: MediaCodec, handler: Handler) = object : Runnable {
    override fun run() {
      if (encoder !== codec) return
      runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
      handler.postDelayed(this, 1000)
    }
  }

  suspend fun stop() = withContext(Dispatchers.Main) {
    encoder = null // late output of the old encoder is dropped from now on
    provider?.unbindAll() // fires the surface result listener → encoder released
    preview = null
    provider = null
  }

  private fun releaseEncoder(codec: MediaCodec, surface: Surface, thread: HandlerThread, handler: Handler, ticker: Runnable) {
    handler.removeCallbacks(ticker)
    if (encoder === codec) encoder = null
    handler.post {
      runCatching { codec.stop() }
      codec.release()
      surface.release()
      thread.quitSafely()
    }
  }

  private fun createVideoEncoder(size: Size, handler: Handler): MediaCodec {
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
      setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
      setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
      setInteger(MediaFormat.KEY_FRAME_RATE, 15)
      setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 15f)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.setCallback(object : MediaCodec.Callback() {
      override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

      override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        try {
          if (codec !== encoder) {
            // Re-review #3: an old encoder draining after unbind/switch; its samples must not reach
            // the ring or a clip of the new session.
            codec.releaseOutputBuffer(index, false)
            return
          }
          val buffer = codec.getOutputBuffer(index)
          val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
          if (buffer != null && info.size > 0 && !isConfig) {
            val bytes = ByteArray(info.size)
            buffer.position(info.offset)
            buffer.get(bytes)
            val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            val boottime = cameraUsesBoottime ?: run {
              val monoUs = System.nanoTime() / 1000
              val bootUs = SystemClock.elapsedRealtimeNanos() / 1000
              bootMinusMonoUs = bootUs - monoUs
              ptsAreBoottime(info.presentationTimeUs, monoUs, bootUs).also {
                cameraUsesBoottime = it
                Log.i(TAG, "video pts on ${if (it) "BOOTTIME" else "MONOTONIC"} (timestamp source REALTIME=$timestampSourceRealtime, boot-mono ${bootMinusMonoUs / 1000} ms)")
              }
            }
            val pts = videoPtsToMonotonicUs(info.presentationTimeUs, boottime, bootMinusMonoUs)
            onVideoSample(EncodedSample(Track.VIDEO, pts, isKey, bytes))
          }
          codec.releaseOutputBuffer(index, false)
        } catch (e: IllegalStateException) {
          // Codec released while a callback was queued.
        }
      }

      override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
        Log.e(TAG, "video encoder error", e)
      }

      override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
        if (codec === encoder) onVideoFormat(format)
      }
    }, handler)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    return codec
  }

  private suspend fun awaitProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      try {
        cont.resume(future.get())
      } catch (e: Exception) {
        cont.resumeWithException(e)
      }
    }, ContextCompat.getMainExecutor(context))
  }

  /**
   * CONTINUOUS_VIDEO autofocus on every use case (CameraX defaults to CONTINUOUS_PICTURE, which on
   * the A50 settled in PASSIVE_UNFOCUSED). Set on both, so the combined capture request agrees.
   */
  @OptIn(ExperimentalCamera2Interop::class)
  private fun continuousVideoFocus(builder: ExtendableBuilder<*>) {
    Camera2Interop.Extender(builder).setCaptureRequestOption(
      CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
    )
  }

  @OptIn(ExperimentalCamera2Interop::class)
  private fun timestampSourceIsRealtime(info: androidx.camera.core.CameraInfo): Boolean =
    runCatching {
      Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    }.getOrDefault(false)

  private companion object {
    const val TAG = "UnmaskCamera"
  }
}
