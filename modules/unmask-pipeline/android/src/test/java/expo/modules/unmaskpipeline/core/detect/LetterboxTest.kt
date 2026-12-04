package expo.modules.unmaskpipeline.core.detect

import org.junit.Assert.assertEquals
import org.junit.Test

class LetterboxTest {
  @Test
  fun letterboxMatchesTsCore() {
    // Plan 1 Task 3 (src/core/detection): 640×480 at 320 → scale 0.5, padX 0, padY 40.
    assertEquals(Letterbox(0.5f, 0f, 40f), computeLetterbox(640, 480, 320))
    // Portrait (post-rotation) frame.
    assertEquals(Letterbox(0.5f, 40f, 0f), computeLetterbox(480, 640, 320))
  }

  @Test
  fun letterboxRoundTrip() {
    val lb = computeLetterbox(1280, 720, 416)
    for ((x, y) in listOf(0f to 0f, 123.4f to 567.8f, 1279f to 719f)) {
      val (ix, iy) = lb.frameToInput(x, y)
      val (fx, fy) = lb.inputToFrame(ix, iy)
      assertEquals(x, fx, 1e-4f)
      assertEquals(y, fy, 1e-4f)
    }
  }
}
