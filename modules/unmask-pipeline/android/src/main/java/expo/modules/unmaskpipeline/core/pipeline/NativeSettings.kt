package expo.modules.unmaskpipeline.core.pipeline

import org.json.JSONObject

/** The settings fields the native side acts on. JS (Zod) has validated them already. */
data class NativeSettings(
  val inferenceRate: Int,
  val minScore: Map<String, Float>,
  val preRollEnabled: Boolean,
  val preRollMs: Long,
  /** Camera2 id; null = the default back camera. */
  val cameraId: String? = null,
) {
  companion object {
    /** Same values as DEFAULT_SETTINGS in src/core/settings. */
    val DEFAULT = NativeSettings(5, mapOf("person" to 0.5f, "trash_bag" to 0.4f), true, 10_000)
  }
}

/** Missing or unreadable fields fall back to [NativeSettings.DEFAULT] one by one. */
fun parseNativeSettings(json: String?): NativeSettings {
  val d = NativeSettings.DEFAULT
  val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return d
  val scores = o.optJSONObject("minScore")
  return NativeSettings(
    inferenceRate = o.optInt("inferenceRate", d.inferenceRate).takeIf { it in 1..60 } ?: d.inferenceRate,
    minScore = d.minScore.mapValues { (cls, def) -> scores?.optDouble(cls)?.takeIf { !it.isNaN() }?.toFloat() ?: def },
    preRollEnabled = if (o.has("preRollEnabled")) o.optBoolean("preRollEnabled", d.preRollEnabled) else d.preRollEnabled,
    preRollMs = o.optLong("preRollMs", d.preRollMs).takeIf { it >= 0 } ?: d.preRollMs,
    cameraId = if (o.isNull("cameraId")) null else o.optString("cameraId").takeIf { it.isNotEmpty() },
  )
}
