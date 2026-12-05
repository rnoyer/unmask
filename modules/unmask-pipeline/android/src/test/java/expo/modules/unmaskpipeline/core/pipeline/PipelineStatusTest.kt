package expo.modules.unmaskpipeline.core.pipeline

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineStatusTest {
  @Test
  fun jsonHasEveryContractField() {
    val json = JSONObject(
      PipelineStatus(
        state = "running", phase = "recording", fps = 14.7, inferenceMs = 36.2, batteryTempC = 31.5,
        thermalStatus = 0, freeBytes = 5_000_000_000, storageWarning = false, preRollActive = true, uptimeS = 42,
      ).toJson(),
    )
    for (key in listOf("state", "phase", "fps", "inferenceMs", "batteryTempC", "thermalStatus", "freeBytes",
      "storageWarning", "preRollActive", "uptimeS")) {
      assertTrue(key, json.has(key))
    }
    assertEquals("recording", json.getString("phase"))
    assertEquals(5_000_000_000, json.getLong("freeBytes"))
    assertFalse(json.has("error"))
  }

  @Test
  fun nullsAndErrorAreWritten() {
    val json = JSONObject(
      PipelineStatus(
        state = "error", phase = null, fps = 0.0, inferenceMs = 0.0, batteryTempC = null, thermalStatus = null,
        freeBytes = 0, storageWarning = true, preRollActive = false, uptimeS = 0, error = "camera failed",
      ).toJson(),
    )
    assertTrue(json.isNull("phase"))
    assertTrue(json.isNull("batteryTempC"))
    assertTrue(json.isNull("thermalStatus"))
    assertEquals("camera failed", json.getString("error"))
  }

  @Test
  fun nonFiniteNumbersBecomeZero() {
    val json = JSONObject(
      PipelineStatus("running", "idle", Double.NaN, Double.POSITIVE_INFINITY, null, null, 1, false, false, 1).toJson(),
    )
    assertEquals(0.0, json.getDouble("fps"), 0.0)
    assertEquals(0.0, json.getDouble("inferenceMs"), 0.0)
  }
}
