package expo.modules.unmaskpipeline.core.pipeline

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CamerasTest {
  // The A50's app-visible cameras (2026-12-04 probe).
  private val a50 = listOf(
    CameraDescription("0", "back", 3.93, autofocus = true),
    CameraDescription("1", "front", 3.75, autofocus = false),
    CameraDescription("2", "front", 3.75, autofocus = false),
  )

  @Test
  fun chosenIdIsUsedWhenAvailable() {
    assertEquals("1", resolveCameraId("1", a50.map { it.id }, defaultId = "0"))
  }

  @Test
  fun nullOrUnknownIdFallsBackToTheDefault() {
    assertEquals("0", resolveCameraId(null, a50.map { it.id }, defaultId = "0"))
    // Ultra-wide on the A50 is a hidden id: not in the list, so the default camera is used.
    assertEquals("0", resolveCameraId("52", a50.map { it.id }, defaultId = "0"))
  }

  @Test
  fun listJsonMarksDefaultAndActive() {
    val json = JSONObject(camerasJson(a50, defaultId = "0", activeId = "1"))
    val cams = json.getJSONArray("cameras")
    assertEquals(3, cams.length())
    val front = cams.getJSONObject(1)
    assertEquals("1", front.getString("id"))
    assertEquals("front", front.getString("facing"))
    assertEquals(3.75, front.getDouble("focalMm"), 1e-9)
    assertEquals(false, front.getBoolean("autofocus"))
    assertEquals(false, front.getBoolean("isDefault"))
    assertEquals(true, front.getBoolean("active"))
    assertEquals(true, cams.getJSONObject(0).getBoolean("isDefault"))
    assertEquals(false, cams.getJSONObject(0).getBoolean("active"))
  }

  @Test
  fun focalLengthMayBeUnknown() {
    val json = JSONObject(camerasJson(listOf(CameraDescription("9", "external", null, false)), "9", null))
    assertEquals(true, json.getJSONArray("cameras").getJSONObject(0).isNull("focalMm"))
  }
}
