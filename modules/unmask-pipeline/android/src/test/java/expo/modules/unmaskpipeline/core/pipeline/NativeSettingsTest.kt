package expo.modules.unmaskpipeline.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeSettingsTest {
  @Test
  fun readsTheNativeFields() {
    val s = parseNativeSettings(
      """{"area":{"x1":0,"y1":0,"x2":1,"y2":1},"inferenceRate":7,"minScore":{"person":0.6,"trash_bag":0.3},
         "preRollEnabled":false,"preRollMs":4000,"tailMs":5000}""",
    )
    assertEquals(NativeSettings(7, mapOf("person" to 0.6f, "trash_bag" to 0.3f), false, 4000), s)
  }

  @Test
  fun missingOrBadFieldsUseDefaults() {
    // Same defaults as DEFAULT_SETTINGS in src/core/settings.
    assertEquals(NativeSettings.DEFAULT, parseNativeSettings(null))
    assertEquals(NativeSettings.DEFAULT, parseNativeSettings("not json"))
    assertEquals(NativeSettings.DEFAULT.copy(inferenceRate = 3), parseNativeSettings("""{"inferenceRate":3}"""))
    assertEquals(NativeSettings(5, mapOf("person" to 0.5f, "trash_bag" to 0.4f), true, 10_000), NativeSettings.DEFAULT)
  }

  @Test
  fun cameraIdIsReadAndNullMeansDefault() {
    assertEquals("1", parseNativeSettings("""{"cameraId":"1"}""").cameraId)
    assertEquals(null, parseNativeSettings("""{"cameraId":null}""").cameraId)
    assertEquals(null, parseNativeSettings("""{"inferenceRate":3}""").cameraId)
    assertEquals(null, NativeSettings.DEFAULT.cameraId)
  }
}
