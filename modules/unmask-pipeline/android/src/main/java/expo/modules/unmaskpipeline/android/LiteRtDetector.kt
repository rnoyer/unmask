package expo.modules.unmaskpipeline.android

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import expo.modules.unmaskpipeline.core.detect.Detection
import expo.modules.unmaskpipeline.core.detect.ModelInfo
import expo.modules.unmaskpipeline.core.detect.ModelLayout
import expo.modules.unmaskpipeline.core.detect.computeLetterbox
import expo.modules.unmaskpipeline.core.detect.decodeEnd2End
import expo.modules.unmaskpipeline.core.detect.decodeRaw
import expo.modules.unmaskpipeline.core.detect.parseModelManifest
import expo.modules.unmaskpipeline.core.detect.yuv420ToChw
import java.io.File

/**
 * YOLO on LiteRT `CompiledModel` (spec §6.1). GPU first, CPU fallback. **Create, run and close it
 * on one thread** (the analysis executor): GPU delegates can be bound to their creating thread.
 * Model files and `manifest.json` live in `<external files>/models/`.
 */
class LiteRtDetector private constructor(
  val info: ModelInfo,
  val accelerator: String,
  private val model: CompiledModel,
  private val inputs: List<TensorBuffer>,
  private val outputs: List<TensorBuffer>,
) : AutoCloseable {
  private val input = FloatArray(3 * info.inputSize * info.inputSize)

  class Result(val detections: List<Detection>, val frameWidth: Int, val frameHeight: Int, val inferenceMs: Double)

  fun detect(image: ImageProxy, minScore: Map<String, Float>): Result {
    val rotation = image.imageInfo.rotationDegrees
    val rotated = rotation == 90 || rotation == 270
    val frameW = if (rotated) image.height else image.width
    val frameH = if (rotated) image.width else image.height
    val (y, u, v) = image.planes
    require(y.pixelStride == 1) { "Y pixel stride ${y.pixelStride} not supported" }
    val t0 = SystemClock.elapsedRealtimeNanos()
    yuv420ToChw(
      y.buffer, u.buffer, v.buffer, image.width, image.height,
      y.rowStride, u.rowStride, u.pixelStride, rotation, info.inputSize, input,
    )
    inputs[0].writeFloat(input)
    model.run(inputs, outputs)
    val out = outputs[0].readFloat()
    val lb = computeLetterbox(frameW, frameH, info.inputSize)
    val detections = when (info.layout) {
      ModelLayout.RAW -> decodeRaw(
        out, info.numClasses, info.anchors, lb, frameW, frameH, minScore,
        inputSize = info.inputSize, normalizedBoxes = info.normalizedBoxes, classNames = info.classNames,
      )
      ModelLayout.END2END -> decodeEnd2End(out, info.rows, lb, frameW, frameH, minScore, info.classNames)
    }
    return Result(detections, frameW, frameH, (SystemClock.elapsedRealtimeNanos() - t0) / 1e6)
  }

  override fun close() {
    inputs.forEach { it.close() }
    outputs.forEach { it.close() }
    model.close()
  }

  companion object {
    private const val TAG = "UnmaskDetector"

    /** S2 choice on the A50 (docs/spikes/S2.md); replaced by the trained model later (ML plan). */
    const val DEFAULT_MODEL = "probe-320-w8a32.tflite"

    fun create(context: Context, file: String = DEFAULT_MODEL): LiteRtDetector {
      val dir = context.getExternalFilesDir("models") ?: error("external files dir unavailable")
      val manifest = File(dir, "manifest.json")
      require(manifest.isFile) { "missing ${manifest.absolutePath}" }
      val info = parseModelManifest(manifest.readText(), file) ?: error("$file not in manifest.json")
      val path = File(dir, file).also { require(it.isFile) { "missing ${it.absolutePath}" } }.absolutePath
      var lastError: Exception? = null
      for ((name, acc) in listOf("GPU" to Accelerator.GPU, "CPU" to Accelerator.CPU)) {
        try {
          val model = CompiledModel.create(path, CompiledModel.Options(acc))
          return LiteRtDetector(info, name, model, model.createInputBuffers(), model.createOutputBuffers())
        } catch (e: Exception) {
          Log.w(TAG, "$name init failed for $file", e)
          lastError = e
        }
      }
      throw IllegalStateException("cannot load $file", lastError)
    }
  }
}
