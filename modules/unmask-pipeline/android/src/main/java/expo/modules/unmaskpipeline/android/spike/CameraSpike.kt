package expo.modules.unmaskpipeline.android.spike

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import expo.modules.unmaskpipeline.android.media.Mp4ClipWriter
import expo.modules.unmaskpipeline.core.eventRateHz
import expo.modules.unmaskpipeline.core.media.EncodedSample
import expo.modules.unmaskpipeline.core.media.SampleRingBuffer
import expo.modules.unmaskpipeline.core.media.Track
import expo.modules.unmaskpipeline.core.media.rebase

/**
 * Spike S1 (native plan Task 2). Binds CameraX Preview (whose surface is an H.264 encoder's input)
 * and ImageAnalysis (YUV, frame counter) on the back camera, records mic audio to AAC, and muxes
 * both to `files/spikes/s1.mp4` for [durationS] seconds. Throwaway code: Task 11 replaces it.
 *
 * Spike S4 reuses it through [start]/[stop] with [Options]: encoders on with output discarded
 * (pre-roll cost) or off (camera + analysis only), and an analysis hook for inference.
 */
class CameraSpike(private val context: Context, private val owner: LifecycleOwner) {

  data class Options(
    /** Run the H.264 + AAC encoders. */
    val encoders: Boolean = true,
    /** Mux encoder output to files/spikes/s1.mp4; false discards it (counted only). */
    val mux: Boolean = true,
    /** Called on the analysis thread for each frame, before the frame is closed. */
    val analyzer: ((ImageProxy) -> Unit)? = null,
    /**
     * Native plan Task 8 Step 5: encoder output goes to this ring buffer (spike clock alignment),
     * and [stop] writes its snapshot to files/spikes/ring.mp4 through Mp4ClipWriter.
     */
    val ring: SampleRingBuffer? = null,
  )

  data class Result(
    val file: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val analysisFrames: Int,
    val analysisWidth: Int,
    val analysisHeight: Int,
    val videoSamples: Int,
    val audioSamples: Int,
    /** Measured between the first and last frame (start-up/bind time excluded); NaN if < 2. */
    val analysisFps: Double,
    val videoFps: Double,
  ) {
    fun toMap(): Map<String, Any> = mapOf(
      "file" to file, "width" to width, "height" to height, "rotationDegrees" to rotationDegrees,
      "analysisFrames" to analysisFrames, "analysisWidth" to analysisWidth,
      "analysisHeight" to analysisHeight, "analysisFps" to analysisFps,
      "videoSamples" to videoSamples, "videoFps" to videoFps,
      "audioSamples" to audioSamples,
    )
  }

  private val tag = "UnmaskS1"
  private val muxerLock = Object()
  private var muxer: MediaMuxer? = null
  private var muxerStarted = false
  private var videoTrack = -1
  private var audioTrack = -1
  private var videoFormat: MediaFormat? = null
  private var audioFormat: MediaFormat? = null
  private var sawVideoKeyframe = false
  private val videoSamples = AtomicInteger()
  private val audioSamples = AtomicInteger()
  private val analysisFrames = AtomicInteger()
  @Volatile private var analysisSize = Size(0, 0)
  @Volatile private var rotationDegrees = 0
  @Volatile private var recording = true

  private var options = Options()
  private var outFile: File? = null
  private var encoderThread: HandlerThread? = null
  private val analysisExecutor = Executors.newSingleThreadExecutor()
  private var provider: ProcessCameraProvider? = null
  private var videoEncoder: MediaCodec? = null
  private var videoSize = Size(0, 0)
  private val videoEos = CountDownLatch(1)
  private var audioThread: Thread? = null
  @Volatile private var firstAnalysisMs = 0L
  @Volatile private var lastAnalysisMs = 0L
  private var firstVideoMs = 0L
  private var lastVideoMs = 0L

  /** First pts per track and the monotonic time it arrived: each track is rebased onto that clock. */
  private val sessionStartUs = System.nanoTime() / 1000
  private var videoBase: Pair<Long, Long>? = null
  private var audioBase: Pair<Long, Long>? = null

  suspend fun run(durationS: Int, options: Options = Options()): Result {
    start(options)
    delay(durationS * 1000L)
    return stop()
  }

  /** On failure, everything already started is released (via [stop]) and the error rethrown. */
  suspend fun start(options: Options) {
    try {
      startInternal(options)
    } catch (e: Throwable) {
      runCatching { stop() }
      throw e
    }
  }

  private suspend fun startInternal(options: Options) {
    this.options = options
    if (options.ring != null) {
      outFile = File(File(context.filesDir, "spikes").apply { mkdirs() }, "ring.mp4").apply { delete() }
    } else if (options.mux) {
      val outDir = File(context.filesDir, "spikes").apply { mkdirs() }
      val file = File(outDir, "s1.mp4").apply { delete() }
      outFile = file
      muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }
    val encoderThread = HandlerThread("UnmaskS1Video").apply { start() }
    this.encoderThread = encoderThread
    val surfaceReady = CountDownLatch(1)

    // CameraX use-case setup (setSurfaceProvider etc.) must run on the main thread.
    val provider = withContext(Dispatchers.Main) {
      val provider = awaitProvider()

      val preview = Preview.Builder()
        .setResolutionSelector(
          ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
              ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build(),
        )
        .build()

      if (options.encoders) preview.setSurfaceProvider(ContextCompat.getMainExecutor(context)) { request ->
        if (videoEncoder != null) {
          // CameraX re-requested the surface: keep the one encoder this spike owns.
          request.willNotProvideSurface()
          return@setSurfaceProvider
        }
        val size = request.resolution
        videoSize = size
        request.setTransformationInfoListener(ContextCompat.getMainExecutor(context)) { info ->
          rotationDegrees = info.rotationDegrees
        }
        val encoder = createVideoEncoder(size, Handler(encoderThread.looper), videoEos)
        val surface: Surface = encoder.createInputSurface()
        encoder.start()
        videoEncoder = encoder
        surfaceReady.countDown()
        request.provideSurface(surface, ContextCompat.getMainExecutor(context)) { surface.release() }
      }

      val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(
          ResolutionSelector.Builder()
            .setResolutionStrategy(
              ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build(),
        )
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .build()
      analysis.setAnalyzer(analysisExecutor) { image ->
        analysisSize = Size(image.width, image.height)
        val now = SystemClock.elapsedRealtime()
        if (analysisFrames.incrementAndGet() == 1) firstAnalysisMs = now
        lastAnalysisMs = now
        try {
          options.analyzer?.invoke(image)
        } finally {
          image.close()
        }
      }

      provider.unbindAll()
      if (options.encoders) {
        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
      } else {
        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
      }
      provider
    }
    this.provider = provider
    if (options.encoders) {
      check(withContext(Dispatchers.IO) { surfaceReady.await(5, TimeUnit.SECONDS) }) {
        "camera never requested a preview surface"
      }
      val audio = AudioCapture()
      audioThread = Thread({ audio.loop() }, "UnmaskS1Audio").apply { start() }
    }
  }

  suspend fun stop(): Result {
    recording = false
    provider?.let { p -> withContext(Dispatchers.Main) { p.unbindAll() } }
    runCatching { videoEncoder?.signalEndOfInputStream() }
    withContext(Dispatchers.IO) {
      audioThread?.join(5000)
      if (videoEncoder != null) videoEos.await(5, TimeUnit.SECONDS)
      // Wait for an analyzer call still in flight (e.g. a model run) before callers release
      // what it uses.
      analysisExecutor.shutdown()
      analysisExecutor.awaitTermination(5, TimeUnit.SECONDS)
    }
    runCatching { videoEncoder?.stop() }
    videoEncoder?.release()
    encoderThread?.quitSafely()
    synchronized(muxerLock) {
      if (muxerStarted) runCatching { muxer?.stop() }
      muxer?.release()
      muxer = null
    }
    options.ring?.let { writeRingClip(it) }
    val videoFps = synchronized(muxerLock) { eventRateHz(videoSamples.get(), firstVideoMs, lastVideoMs) }
    return Result(
      file = outFile?.absolutePath ?: "", width = videoSize.width, height = videoSize.height,
      rotationDegrees = rotationDegrees, analysisFrames = analysisFrames.get(),
      analysisWidth = analysisSize.width, analysisHeight = analysisSize.height,
      videoSamples = videoSamples.get(), audioSamples = audioSamples.get(),
      analysisFps = eventRateHz(analysisFrames.get(), firstAnalysisMs, lastAnalysisMs), videoFps = videoFps,
    )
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

  private fun createVideoEncoder(size: Size, handler: Handler, eos: CountDownLatch): MediaCodec {
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
      setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
      setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
      setInteger(MediaFormat.KEY_FRAME_RATE, 15)
      setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
      // The camera may deliver 30 fps; the encoder drops frames down to 15 (API 29+).
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 15f)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.setCallback(object : MediaCodec.Callback() {
      override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

      override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        val buffer = codec.getOutputBuffer(index)
        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        if (buffer != null && info.size > 0 && !isConfig) {
          val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
          writeSample(isVideo = true, buffer = buffer, info = info, isKey = isKey)
        }
        codec.releaseOutputBuffer(index, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos.countDown()
      }

      override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
        Log.e(tag, "video encoder error", e)
        eos.countDown()
      }

      override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
        synchronized(muxerLock) {
          videoFormat = format
          maybeStartMuxer()
        }
      }
    }, handler)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    return codec
  }

  /** Call with [muxerLock] held. */
  private fun maybeStartMuxer() {
    val m = muxer ?: return
    if (muxerStarted || videoFormat == null || audioFormat == null) return
    videoTrack = m.addTrack(videoFormat!!)
    audioTrack = m.addTrack(audioFormat!!)
    m.setOrientationHint(rotationDegrees)
    m.start()
    muxerStarted = true
  }

  private fun writeSample(isVideo: Boolean, buffer: java.nio.ByteBuffer, info: MediaCodec.BufferInfo, isKey: Boolean) {
    synchronized(muxerLock) {
      options.ring?.let { ring ->
        if (videoFormat == null || audioFormat == null) return // formats first, as the muxer path
        val nowUs = System.nanoTime() / 1000
        val base = if (isVideo) {
          videoBase ?: (info.presentationTimeUs to nowUs).also { videoBase = it }
        } else {
          audioBase ?: (info.presentationTimeUs to nowUs).also { audioBase = it }
        }
        val pts = info.presentationTimeUs - base.first + (base.second - sessionStartUs)
        val bytes = ByteArray(info.size)
        buffer.position(info.offset)
        buffer.get(bytes)
        ring.add(EncodedSample(if (isVideo) Track.VIDEO else Track.AUDIO, pts, isVideo && isKey || !isVideo, bytes))
        if (isVideo) countVideoSample() else audioSamples.incrementAndGet()
        return
      }
      if (muxer == null && !options.mux) {
        // Discard mode (S4): the encoders run, output is only counted.
        if (isVideo) countVideoSample() else audioSamples.incrementAndGet()
        return
      }
      if (!muxerStarted) return
      if (isVideo) {
        if (!sawVideoKeyframe && !isKey) return
        sawVideoKeyframe = true
      }
      val nowUs = System.nanoTime() / 1000
      val base = if (isVideo) {
        videoBase ?: (info.presentationTimeUs to nowUs).also { videoBase = it }
      } else {
        audioBase ?: (info.presentationTimeUs to nowUs).also { audioBase = it }
      }
      val pts = info.presentationTimeUs - base.first + (base.second - sessionStartUs)
      val out = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
      muxer?.writeSampleData(if (isVideo) videoTrack else audioTrack, buffer, out)
      if (isVideo) countVideoSample() else audioSamples.incrementAndGet()
    }
  }

  /** Snapshot → rebase on its first keyframe → Mp4ClipWriter. Logged as `UnmaskS1: ring clip …`. */
  private fun writeRingClip(ring: SampleRingBuffer) {
    val file = outFile ?: return
    val snapshot = ring.snapshot()
    val video = synchronized(muxerLock) { videoFormat }
    val audio = synchronized(muxerLock) { audioFormat }
    if (snapshot.isEmpty() || video == null) {
      Log.w(tag, "ring clip: nothing to write (samples=${snapshot.size})")
      return
    }
    val startUs = snapshot.first().ptsUs
    val samples = rebase(snapshot, startUs)
    val writer = Mp4ClipWriter(file, video, audio, rotationDegrees)
    samples.forEach(writer::write)
    val ok = writer.close()
    val videoSpanUs = samples.last { it.track == Track.VIDEO }.ptsUs
    Log.i(
      tag,
      "ring clip ok=$ok samples=${samples.size} written=${writer.writtenSamples} dropped=${writer.droppedSamples} " +
        "videoSpanS=${videoSpanUs / 1e6} ringBytes=${ring.sizeBytes} file=${file.length()}",
    )
  }

  /** Call with [muxerLock] held. */
  private fun countVideoSample() {
    val now = SystemClock.elapsedRealtime()
    if (videoSamples.incrementAndGet() == 1) firstVideoMs = now
    lastVideoMs = now
  }

  private inner class AudioCapture {
    private val sampleRate = 44_100

    @SuppressLint("MissingPermission") // checked by the module before run()
    fun loop() {
      val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
      val record = AudioRecord(
        MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, minBuf * 4,
      )
      val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 4)
      }
      val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
      codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      codec.start()
      record.startRecording()
      var samplesRead = 0L
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      var outputDone = false
      try {
        while (!outputDone) {
          if (!inputDone) {
            val inIndex = codec.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
              val inBuf = codec.getInputBuffer(inIndex)!!
              val pts = samplesRead * 1_000_000L / sampleRate
              if (!recording) {
                codec.queueInputBuffer(inIndex, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
              } else {
                inBuf.clear()
                val read = record.read(inBuf, inBuf.capacity())
                if (read > 0) {
                  codec.queueInputBuffer(inIndex, 0, read, pts, 0)
                  samplesRead += read / 2
                } else {
                  codec.queueInputBuffer(inIndex, 0, 0, pts, 0)
                }
              }
            }
          }
          // Drain every ready output without blocking: waiting here starves AudioRecord, which
          // then overflows (seen on the emulator: "RecordThread: buffer overflow", half the audio lost).
          while (true) {
            val outIndex = codec.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) break
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
              synchronized(muxerLock) {
                audioFormat = codec.outputFormat
                maybeStartMuxer()
              }
              continue
            }
            if (outIndex < 0) continue
            val outBuf = codec.getOutputBuffer(outIndex)
            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (outBuf != null && info.size > 0 && !isConfig) {
              writeSample(isVideo = false, buffer = outBuf, info = info, isKey = true)
            }
            codec.releaseOutputBuffer(outIndex, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
              outputDone = true
              break
            }
          }
        }
      } catch (e: Exception) {
        Log.e(tag, "audio loop failed", e)
      } finally {
        record.stop()
        record.release()
        codec.stop()
        codec.release()
      }
    }
  }
}
