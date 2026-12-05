package expo.modules.unmaskpipeline.core.detect

import org.junit.Assert.assertEquals
import org.junit.Test

class RateLimiterTest {
  private fun countTrues(limiter: RateLimiter, frameTimesMs: List<Long>) = frameTimesMs.count { limiter.shouldRun(it) }

  @Test
  fun rateLimiter5Hz() {
    // Plan Task 9: 100 calls over 1000 ms evenly spaced gives exactly 5 trues.
    assertEquals(5, countTrues(RateLimiter(5), (0 until 100).map { it * 10L }))
  }

  @Test
  fun cameraFrameRateDoesNotQuantizeTheRate() {
    // A50 S4: analysis at ~16 fps. "≥ 200 ms since the last run" fires every 4th frame (4 Hz).
    // The limiter must average the target rate over frame boundaries: 10 s → 50 runs.
    val frames16fps = (0 until 160).map { it * 1000L / 16 }
    assertEquals(50, countTrues(RateLimiter(5), frames16fps))
    val frames12fps = (0 until 120).map { it * 1000L / 12 }
    assertEquals(50, countTrues(RateLimiter(5), frames12fps))
  }

  @Test
  fun neverAboveTarget() {
    // 60 fps for 10 s: at most 5 Hz.
    assertEquals(50, countTrues(RateLimiter(5), (0 until 600).map { it * 1000L / 60 }))
  }

  @Test
  fun noBurstAfterAGap() {
    val limiter = RateLimiter(5)
    countTrues(limiter, (0 until 10).map { it * 100L }) // up to 900 ms
    // 3 s without frames, then 16 fps for 1 s: no catch-up burst, 5 runs at most.
    assertEquals(5, countTrues(limiter, (0 until 16).map { 4000L + it * 1000L / 16 }))
  }

  @Test
  fun targetChangeTakesEffect() {
    val limiter = RateLimiter(5)
    countTrues(limiter, (0 until 10).map { it * 100L })
    limiter.targetHz = 2
    assertEquals(2, countTrues(limiter, (0 until 100).map { 1000L + it * 10L }))
  }
}
