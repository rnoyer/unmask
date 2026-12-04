package expo.modules.unmaskpipeline.core.detect

import org.json.JSONObject

enum class ModelLayout { RAW, END2END }

/** One `models/manifest.json` entry written by `ml/scripts/export_models.py`. */
data class ModelInfo(
  val file: String,
  val inputSize: Int,
  val layout: ModelLayout,
  /** `box_units == "normalized"` (0–1 of the input); false = input pixels. */
  val normalizedBoxes: Boolean,
  /** Model class index → name. */
  val classNames: List<String>,
  /** Raw: `(1, 4 + nc, anchors)`; end2end: `(1, rows, 6)`. */
  val outputShape: List<Int>,
) {
  val numClasses get() = classNames.size
  val anchors get() = outputShape[2]
  val rows get() = outputShape[1]
}

/** The entry for [file], or null if the manifest has none. */
fun parseModelManifest(json: String, file: String): ModelInfo? {
  val entries = JSONObject(json).getJSONArray("entries")
  for (i in 0 until entries.length()) {
    val e = entries.getJSONObject(i)
    if (e.getString("file") != file) continue
    val layout = when (val l = e.getString("layout")) {
      "raw" -> ModelLayout.RAW
      "end2end" -> ModelLayout.END2END
      else -> throw IllegalArgumentException("unknown layout $l")
    }
    val names = e.getJSONObject("names")
    val classNames = names.keys().asSequence().map { it.toInt() to names.getString(it) }.sortedBy { it.first }
      .mapIndexed { i, (index, name) -> require(index == i) { "class indices must be 0..n-1" }; name }.toList()
    val shape = e.getJSONArray("output_shape")
    return ModelInfo(
      file = file,
      inputSize = e.getInt("imgsz"),
      layout = layout,
      normalizedBoxes = e.optString("box_units", "pixels") == "normalized",
      classNames = classNames,
      outputShape = (0 until shape.length()).map { shape.getInt(it) },
    )
  }
  return null
}
