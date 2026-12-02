package expo.modules.unmaskpipeline.android.spike

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import expo.modules.unmaskpipeline.core.LatencyStats
import java.io.File

/**
 * Spike S2 (native plan Task 3): LiteRT `CompiledModel` latency on zero input, one-shot and
 * sustained at a fixed rate. Model files live in `<external files>/models/` (pushed with adb).
 */
class InferenceBenchmark(private val context: Context) {

  class Loaded(val model: CompiledModel, val inputs: List<TensorBuffer>, val outputs: List<TensorBuffer>, val inputZeros: FloatArray) : AutoCloseable {
    fun runOnce(): FloatArray {
      inputs[0].writeFloat(inputZeros)
      model.run(inputs, outputs)
      return outputs[0].readFloat()
    }

    override fun close() {
      inputs.forEach { it.close() }
      outputs.forEach { it.close() }
      model.close()
    }
  }

  fun modelFile(name: String): File {
    val dir = context.getExternalFilesDir("models") ?: error("external files dir unavailable")
    val file = File(dir, name)
    require(file.isFile) { "model not found: ${file.absolutePath}" }
    return file
  }

  /** Returns the loaded model and the init time in ms. */
  fun load(name: String, accelerator: String, inputSize: Int): Pair<Loaded, Double> {
    val acc = when (accelerator) {
      "CPU" -> Accelerator.CPU
      "GPU" -> Accelerator.GPU
      else -> throw IllegalArgumentException("accelerator must be CPU or GPU, got $accelerator")
    }
    val start = SystemClock.elapsedRealtimeNanos()
    val model = CompiledModel.create(modelFile(name).absolutePath, CompiledModel.Options(acc))
    val inputs = model.createInputBuffers()
    val outputs = model.createOutputBuffers()
    val initMs = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
    return Loaded(model, inputs, outputs, FloatArray(3 * inputSize * inputSize)) to initMs
  }

  fun benchmark(name: String, accelerator: String, inputSize: Int, runs: Int): Map<String, Any> {
    val (loaded, initMs) = try {
      load(name, accelerator, inputSize)
    } catch (e: Exception) {
      return mapOf("file" to name, "accelerator" to accelerator, "error" to (e.message ?: e.toString()))
    }
    loaded.use { model ->
      var outputElements = 0
      repeat(10) { outputElements = model.runOnce().size }
      val stats = LatencyStats()
      repeat(runs) {
        val t0 = SystemClock.elapsedRealtimeNanos()
        model.runOnce()
        stats.add((SystemClock.elapsedRealtimeNanos() - t0) / 1e6)
      }
      return mapOf(
        "file" to name, "accelerator" to accelerator, "initMs" to initMs,
        "meanMs" to stats.mean(), "p95Ms" to stats.p95(), "runs" to stats.count,
        "outputElements" to outputElements,
      )
    }
  }

  // ---- sustained mode ----

  @Volatile private var sustainedThread: Thread? = null
  @Volatile private var sustainedStop = false
  private var sustainedStats = LatencyStats()
  private var tempStartC = Double.NaN
  private var maxThermalStatus = 0
  private var sustainedError: String? = null

  fun startSustained(name: String, accelerator: String, inputSize: Int, hz: Int) {
    check(sustainedThread == null) { "sustained inference already running" }
    require(hz in 1..60) { "hz must be 1..60" }
    sustainedStop = false
    sustainedStats = LatencyStats()
    sustainedError = null
    tempStartC = batteryTempC()
    maxThermalStatus = thermalStatus()
    val periodNs = 1_000_000_000L / hz
    sustainedThread = Thread({
      try {
        load(name, accelerator, inputSize).first.use { loaded ->
          var next = SystemClock.elapsedRealtimeNanos()
          while (!sustainedStop) {
            val t0 = SystemClock.elapsedRealtimeNanos()
            loaded.runOnce()
            sustainedStats.add((SystemClock.elapsedRealtimeNanos() - t0) / 1e6)
            maxThermalStatus = maxOf(maxThermalStatus, thermalStatus())
            next += periodNs
            val sleepMs = (next - SystemClock.elapsedRealtimeNanos()) / 1_000_000
            if (sleepMs > 0) Thread.sleep(sleepMs) else next = SystemClock.elapsedRealtimeNanos()
          }
        }
      } catch (e: Exception) {
        sustainedError = e.message ?: e.toString()
      }
    }, "UnmaskS2Sustained").apply { start() }
  }

  fun stopSustained(): Map<String, Any?> {
    val thread = sustainedThread ?: error("sustained inference is not running")
    sustainedStop = true
    thread.join(5000)
    sustainedThread = null
    return mapOf(
      "runs" to sustainedStats.count, "meanMs" to sustainedStats.mean(), "p95Ms" to sustainedStats.p95(),
      "tempStartC" to tempStartC, "tempEndC" to batteryTempC(), "maxThermalStatus" to maxThermalStatus,
      "error" to sustainedError,
    )
  }

  private fun batteryTempC(): Double {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    return if (tenths == Int.MIN_VALUE) Double.NaN else tenths / 10.0
  }

  private fun thermalStatus(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
    } else {
      -1
    }
}
