package expo.modules.unmaskpipeline.android.spike

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.camera.core.ImageProxy
import androidx.lifecycle.LifecycleOwner
import expo.modules.unmaskpipeline.core.cpuPercent
import expo.modules.unmaskpipeline.core.cpuTicksFromProcStat
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Spike S4 (native plan Task 5): pre-roll cost. Camera + analysis + inference at 5 Hz on real
 * frames always run; with `encodersAlwaysOn` the H.264/AAC encoders also run and their output is
 * discarded. Samples CPU (% of one core), battery temperature and level every 10 s.
 */
class SoakSpike(
  private val context: Context,
  owner: LifecycleOwner,
  private val encodersAlwaysOn: Boolean,
  private val model: String,
  private val accelerator: String,
  private val inputSize: Int,
) {
  private val camera = CameraSpike(context, owner)
  private val benchmark = InferenceBenchmark(context)
  private var loaded: InferenceBenchmark.Loaded? = null
  private val input = FloatArray(3 * inputSize * inputSize)
  private var lastInferenceMs = 0L
  @Volatile private var inferences = 0
  @Volatile private var inferenceError: String? = null

  private val clockTicks = Os.sysconf(OsConstants._SC_CLK_TCK)
  private var sampler: Thread? = null
  @Volatile private var sampling = true
  private val cpuSamples = ArrayList<Double>()
  private var startedAtMs = 0L
  private var tempStartC = Double.NaN
  private var tempMaxC = Double.NaN
  private var batteryStartPct = -1

  suspend fun start() {
    loaded = benchmark.load(model, accelerator, inputSize).first
    startedAtMs = SystemClock.elapsedRealtime()
    tempStartC = batteryTempC()
    tempMaxC = tempStartC
    batteryStartPct = batteryPct()
    camera.start(CameraSpike.Options(encoders = encodersAlwaysOn, mux = false, analyzer = ::onFrame))
    sampler = Thread({ sampleLoop() }, "UnmaskS4Sampler").apply { start() }
  }

  suspend fun stop(): Map<String, Any?> {
    sampling = false
    sampler?.interrupt()
    sampler?.join(2000)
    val cameraResult = camera.stop()
    loaded?.close()
    loaded = null
    val minutes = (SystemClock.elapsedRealtime() - startedAtMs) / 60_000.0
    return mapOf(
      "minutes" to minutes, "encodersAlwaysOn" to encodersAlwaysOn,
      "tempStartC" to tempStartC, "tempEndC" to batteryTempC(), "tempMaxC" to tempMaxC,
      "batteryStartPct" to batteryStartPct, "batteryEndPct" to batteryPct(),
      "cpuPctMean" to synchronized(cpuSamples) { if (cpuSamples.isEmpty()) Double.NaN else cpuSamples.average() },
      "inferences" to inferences, "inferenceHz" to inferences / (minutes * 60.0),
      "analysisFrames" to cameraResult.analysisFrames, "videoSamples" to cameraResult.videoSamples,
      "audioSamples" to cameraResult.audioSamples, "error" to inferenceError,
    )
  }

  private fun onFrame(image: ImageProxy) {
    val now = SystemClock.elapsedRealtime()
    if (now - lastInferenceMs < 200) return // 5 Hz
    lastInferenceMs = now
    val model = loaded ?: return
    try {
      letterboxYuvToNchw(image, input, inputSize)
      model.inputs[0].writeFloat(input)
      model.model.run(model.inputs, model.outputs)
      model.outputs[0].readFloat()
      inferences++
    } catch (e: Exception) {
      inferenceError = e.message ?: e.toString()
    }
  }

  private fun sampleLoop() {
    var lastTicks = readCpuTicks()
    var lastAt = SystemClock.elapsedRealtime()
    while (sampling) {
      try {
        Thread.sleep(10_000)
      } catch (_: InterruptedException) {
        break
      }
      val ticks = readCpuTicks()
      val at = SystemClock.elapsedRealtime()
      if (ticks != null && lastTicks != null) {
        synchronized(cpuSamples) { cpuSamples.add(cpuPercent(ticks - lastTicks, at - lastAt, clockTicks)) }
      }
      lastTicks = ticks
      lastAt = at
      val t = batteryTempC()
      if (!t.isNaN() && (tempMaxC.isNaN() || t > tempMaxC)) tempMaxC = t
    }
  }

  private fun readCpuTicks(): Long? = try {
    cpuTicksFromProcStat(File("/proc/self/stat").readText())
  } catch (_: Exception) {
    null
  }

  private fun batteryIntent(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

  private fun batteryTempC(): Double {
    val tenths = batteryIntent()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    return if (tenths == Int.MIN_VALUE) Double.NaN else tenths / 10.0
  }

  private fun batteryPct(): Int =
    (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
      .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

  companion object {
    /**
     * Spike-quality preprocessing: letterbox a YUV_420_888 frame into an NCHW float RGB 0–1 tensor
     * (nearest neighbour, BT.601, pad 114/255). Task 9 replaces it with the tested version.
     */
    fun letterboxYuvToNchw(image: ImageProxy, out: FloatArray, size: Int) {
      val w = image.width
      val h = image.height
      val scale = min(size.toFloat() / w, size.toFloat() / h)
      val newW = (w * scale).roundToInt()
      val newH = (h * scale).roundToInt()
      val padX = (size - newW) / 2
      val padY = (size - newH) / 2
      val pad = 114f / 255f
      out.fill(pad)
      val yPlane = image.planes[0]
      val uPlane = image.planes[1]
      val vPlane = image.planes[2]
      val yBuf = yPlane.buffer
      val uBuf = uPlane.buffer
      val vBuf = vPlane.buffer
      val plane = size * size
      for (oy in 0 until newH) {
        val sy = min(h - 1, (oy / scale).toInt())
        for (ox in 0 until newW) {
          val sx = min(w - 1, (ox / scale).toInt())
          val y = (yBuf.get(sy * yPlane.rowStride + sx * yPlane.pixelStride).toInt() and 0xFF).toFloat()
          val uvRow = sy / 2
          val uvCol = sx / 2
          val u = (uBuf.get(uvRow * uPlane.rowStride + uvCol * uPlane.pixelStride).toInt() and 0xFF) - 128f
          val v = (vBuf.get(uvRow * vPlane.rowStride + uvCol * vPlane.pixelStride).toInt() and 0xFF) - 128f
          val idx = (oy + padY) * size + (ox + padX)
          out[idx] = ((y + 1.402f * v) / 255f).coerceIn(0f, 1f)
          out[plane + idx] = ((y - 0.344f * u - 0.714f * v) / 255f).coerceIn(0f, 1f)
          out[2 * plane + idx] = ((y + 1.772f * u) / 255f).coerceIn(0f, 1f)
        }
      }
    }
  }
}
