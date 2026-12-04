package expo.modules.unmaskpipeline.core.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloDecodeTest {
  private val ms = mapOf("person" to 0.5f, "trash_bag" to 0.4f)
  private val lb = computeLetterbox(640, 480, 320)

  private fun e2e(vararg row: Float, rows: Int = 1) = decodeEnd2End(row, rows, lb, 640, 480, ms)

  @Test
  fun decodeEnd2EndUsesTheManifestClassNames() {
    // Review #6: a COCO end2end model's class 1 is "bicycle", not the app's trash_bag.
    val coco = listOf("person", "bicycle")
    assertTrue(decodeEnd2End(floatArrayOf(80f, 140f, 160f, 200f, 0.9f, 1f), 1, lb, 640, 480, ms, coco).isEmpty())
    assertEquals("person", decodeEnd2End(floatArrayOf(80f, 140f, 160f, 200f, 0.9f, 0f), 1, lb, 640, 480, ms, coco).single().cls)
  }

  // Same vectors as src/core/detection/yolo26.test.ts (plan 1 Task 3).
  @Test
  fun decodeEnd2EndSameVectorsAsTs() {
    val bag = e2e(80f, 140f, 160f, 200f, 0.9f, 1f).single()
    assertEquals("trash_bag", bag.cls)
    assertEquals(0.25f, bag.box.x1, 1e-5f)
    assertEquals(200f / 480, bag.box.y1, 1e-5f)
    assertEquals(0.5f, bag.box.x2, 1e-5f)
    assertEquals(320f / 480, bag.box.y2, 1e-5f)
    // Below the per-class threshold.
    assertTrue(e2e(80f, 140f, 160f, 200f, 0.3f, 1f).isEmpty())
    // Unknown class id.
    assertTrue(e2e(80f, 140f, 160f, 200f, 0.9f, 5f).isEmpty())
    // Clamps boxes leaking into the padding.
    assertEquals(Box(0f, 0f, 1f, 1f), e2e(0f, 0f, 400f, 300f, 0.9f, 0f).single().box)
    // Box entirely inside the padding.
    assertTrue(e2e(10f, 0f, 50f, 30f, 0.9f, 0f).isEmpty())
    // Output shorter than rows × 6.
    assertThrows(IllegalArgumentException::class.java) { e2e(80f, 140f, 160f, 200f, 0.9f, 1f, rows = 2) }
  }

  /** Raw layout (1, 4+nc, A): channel c of anchor a at out[c * A + a]. Boxes cx,cy,w,h normalised 0–1. */
  private fun raw(anchors: List<FloatArray>): FloatArray {
    val channels = anchors.first().size
    val out = FloatArray(channels * anchors.size)
    anchors.forEachIndexed { a, values -> values.forEachIndexed { c, v -> out[c * anchors.size + a] = v } }
    return out
  }

  @Test
  fun decodeRawPicksBestClassAndNms() {
    val w = 0.2f
    val shift = w / 9 // same-size boxes shifted by w/9 overlap with IoU 0.8
    val out = raw(
      listOf(
        floatArrayOf(0.5f, 0.5f, w, w, 0.9f, 0.1f), // person 0.9
        floatArrayOf(0.5f + shift, 0.5f, w, w, 0.8f, 0.1f), // person 0.8, IoU 0.8 with the first → suppressed
        floatArrayOf(0.5f, 0.5f, w, w, 0.2f, 0.7f), // trash_bag 0.7 on the same box → kept (class-wise NMS)
        floatArrayOf(0.1f, 0.5f, 0.05f, 0.05f, 0.3f, 0.1f), // best person 0.3 < 0.5 → dropped
      ),
    )
    val dets = decodeRaw(out, numClasses = 2, anchors = 4, lb = lb, frameW = 640, frameH = 480, minScore = ms, inputSize = 320)
    assertEquals(listOf("person" to 0.9f, "trash_bag" to 0.7f), dets.map { it.cls to it.score })
    // cx,cy,w,h (0.5, 0.5, 0.2, 0.2) of the 320 input → (128,128)-(192,192) px → frame (256,176)-(384,304).
    val box = dets.first().box
    assertEquals(0.4f, box.x1, 1e-5f)
    assertEquals(176f / 480, box.y1, 1e-5f)
    assertEquals(0.6f, box.x2, 1e-5f)
    assertEquals(304f / 480, box.y2, 1e-5f)
  }

  @Test
  fun decodeRawKeepsLowerOverlapAndPixelUnits() {
    // IoU well below 0.5: both persons kept. Box units in input pixels (box_units "pixels").
    val out = raw(
      listOf(
        floatArrayOf(100f, 160f, 40f, 40f, 0.9f, 0f),
        floatArrayOf(140f, 160f, 40f, 40f, 0.8f, 0f),
      ),
    )
    val dets = decodeRaw(out, 2, 2, lb, 640, 480, ms, inputSize = 320, normalizedBoxes = false)
    assertEquals(2, dets.size)
    assertEquals(160f / 640, dets[0].box.x1, 1e-5f)
  }

  @Test
  fun decodeRawMapsModelClassesByName() {
    // A COCO-style model: index 1 is "bicycle", not trash_bag. Only app classes survive, and an
    // anchor's best *app* class is used (a person scoring under a stronger bicycle is still a person).
    val names = listOf("person", "bicycle", "trash_bag")
    val out = raw(
      listOf(
        floatArrayOf(0.5f, 0.5f, 0.2f, 0.2f, 0.6f, 0.95f, 0.0f),
        floatArrayOf(0.2f, 0.2f, 0.1f, 0.1f, 0.0f, 0.99f, 0.0f),
      ),
    )
    val dets = decodeRaw(out, 3, 2, lb, 640, 480, ms, inputSize = 320, classNames = names)
    assertEquals(listOf("person" to 0.6f), dets.map { it.cls to it.score })
  }

  @Test
  fun decodeRawRejectsShortOutput() {
    assertThrows(IllegalArgumentException::class.java) {
      decodeRaw(FloatArray(10), 2, 4, lb, 640, 480, ms, inputSize = 320)
    }
  }
}
