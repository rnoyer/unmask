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
import expo.modules.unmaskpipeline.core.eventRateHz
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

  /** One sustained run: its own stop flag and stats, so a run that fails to stop never writes
   *  into the next run's numbers. */
  private class SustainedRun(val hz: Int) {
    @Volatile var stop = false
    val stats = LatencyStats()
    @Volatile var error: String? = null
    @Volatile var maxThermalStatus = 0
    @Volatile var firstRunMs = 0L
    @Volatile var lastRunMs = 0L
    var tempStartC = Double.NaN
    var thread: Thread? = null
  }

  private var sustained: SustainedRun? = null

  fun startSustained(name: String, accelerator: String, inputSize: Int, hz: Int) {
    require(hz in 1..60) { "hz must be 1..60" }
    sustained?.let { previous ->
      check(previous.thread?.isAlive != true) { "a sustained run is still running or failed to stop" }
    }
    val run = SustainedRun(hz)
    run.tempStartC = batteryTempC()
    run.maxThermalStatus = thermalStatus()
    val periodNs = 1_000_000_000L / hz
    run.thread = Thread({
      try {
        load(name, accelerator, inputSize).first.use { loaded ->
          var next = SystemClock.elapsedRealtimeNanos()
          while (!run.stop) {
            val t0 = SystemClock.elapsedRealtimeNanos()
            loaded.runOnce()
            val t1 = SystemClock.elapsedRealtimeNanos()
            synchronized(run.stats) { run.stats.add((t1 - t0) / 1e6) }
            val doneMs = t1 / 1_000_000
            if (run.firstRunMs == 0L) run.firstRunMs = doneMs
            run.lastRunMs = doneMs
            run.maxThermalStatus = maxOf(run.maxThermalStatus, thermalStatus())
            next += periodNs
            val sleepMs = (next - SystemClock.elapsedRealtimeNanos()) / 1_000_000
            if (sleepMs > 0) Thread.sleep(sleepMs) else next = SystemClock.elapsedRealtimeNanos()
          }
        }
      } catch (e: InterruptedException) {
        // stopped while sleeping
      } catch (e: Exception) {
        run.error = e.message ?: e.toString()
      }
    }, "UnmaskS2Sustained").apply { start() }
    sustained = run
  }

  /** Stops the current run. If its thread does not stop within 5 s it stays registered, and
   *  [startSustained] refuses to start another until it has. */
  fun stopSustained(): Map<String, Any?> {
    val run = sustained ?: error("sustained inference is not running")
    run.stop = true
    run.thread?.interrupt()
    run.thread?.join(5000)
    val stopped = run.thread?.isAlive != true
    if (stopped) sustained = null
    val (count, mean, p95) = synchronized(run.stats) { Triple(run.stats.count, run.stats.mean(), run.stats.p95()) }
    return mapOf(
      "runs" to count, "meanMs" to mean, "p95Ms" to p95, "targetHz" to run.hz,
      "elapsedS" to (run.lastRunMs - run.firstRunMs) / 1000.0,
      "achievedHz" to eventRateHz(count, run.firstRunMs, run.lastRunMs),
      "tempStartC" to run.tempStartC, "tempEndC" to batteryTempC(), "maxThermalStatus" to run.maxThermalStatus,
      "error" to (run.error ?: if (stopped) null else "sustained thread did not stop within 5 s"),
    )
  }

  /** Stops any sustained run without waiting (module destroy / JS reload). */
  fun shutdown() {
    sustained?.let { it.stop = true; it.thread?.interrupt() }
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
