package expo.modules.unmaskpipeline.core.pipeline

import org.json.JSONObject

/** `GET /api/status` (spec §6.3.1). */
data class PipelineStatus(
  val state: String,
  val phase: String?,
  val fps: Double,
  val inferenceMs: Double,
  val batteryTempC: Double?,
  val thermalStatus: Int?,
  val freeBytes: Long,
  val storageWarning: Boolean,
  val preRollActive: Boolean,
  val uptimeS: Long,
  val error: String? = null,
) {
  fun toJson(): String {
    val o = JSONObject()
      .put("state", state)
      .put("phase", phase ?: JSONObject.NULL)
      .put("fps", finite(fps))
      .put("inferenceMs", finite(inferenceMs))
      .put("batteryTempC", batteryTempC?.takeIf { it.isFinite() } ?: JSONObject.NULL)
      .put("thermalStatus", thermalStatus ?: JSONObject.NULL)
      .put("freeBytes", freeBytes)
      .put("storageWarning", storageWarning)
      .put("preRollActive", preRollActive)
      .put("uptimeS", uptimeS)
    if (error != null) o.put("error", error)
    return o.toString()
  }

  private fun finite(v: Double) = if (v.isFinite()) v else 0.0
}
