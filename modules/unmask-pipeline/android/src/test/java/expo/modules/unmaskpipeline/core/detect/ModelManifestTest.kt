package expo.modules.unmaskpipeline.core.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelManifestTest {
  private val json = """
    {"entries": [
      {"file": "probe-320-w8a32.tflite", "format": "litert", "imgsz": 320, "quantize": "w8a32",
       "input_shape": [1, 3, 320, 320], "output_shape": [1, 84, 2100], "layout": "raw",
       "box_units": "normalized", "names": {"0": "person", "2": "car", "1": "bicycle"}},
      {"file": "model.onnx", "format": "onnx", "imgsz": 416, "input_shape": [1, 3, 416, 416],
       "output_shape": [1, 300, 6], "layout": "end2end", "box_units": "pixels",
       "names": {"0": "person", "1": "trash_bag"}}
    ]}
  """.trimIndent()

  @Test
  fun parsesRawEntry() {
    val m = parseModelManifest(json, "probe-320-w8a32.tflite")!!
    assertEquals(320, m.inputSize)
    assertEquals(ModelLayout.RAW, m.layout)
    assertEquals(true, m.normalizedBoxes)
    assertEquals(listOf("person", "bicycle", "car"), m.classNames) // ordered by index
    assertEquals(3, m.numClasses)
    assertEquals(2100, m.anchors)
  }

  @Test
  fun parsesEnd2EndEntry() {
    val m = parseModelManifest(json, "model.onnx")!!
    assertEquals(ModelLayout.END2END, m.layout)
    assertEquals(false, m.normalizedBoxes)
    assertEquals(300, m.rows)
  }

  @Test
  fun missingFileIsNull() {
    assertNull(parseModelManifest(json, "nope.tflite"))
  }

  @Test
  fun unknownLayoutThrows() {
    val bad = json.replace("\"layout\": \"raw\"", "\"layout\": \"weird\"")
    assertThrows(IllegalArgumentException::class.java) { parseModelManifest(bad, "probe-320-w8a32.tflite") }
  }
}
