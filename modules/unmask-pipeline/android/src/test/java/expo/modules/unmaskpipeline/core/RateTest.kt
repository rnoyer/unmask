package expo.modules.unmaskpipeline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateTest {
  @Test
  fun intervalsBetweenFirstAndLastSample() {
    // 16 frames, first at 0 ms, last at 1000 ms: 15 intervals in 1 s = 15 Hz.
    assertEquals(15.0, eventRateHz(count = 16, firstMs = 0, lastMs = 1000), 1e-9)
  }

  @Test
  fun startupDelayDoesNotLowerTheRate() {
    // Same 16 frames, but the clock started 2 s earlier (bind time): still 15 Hz.
    assertEquals(15.0, eventRateHz(count = 16, firstMs = 2000, lastMs = 3000), 1e-9)
  }

  @Test
  fun fewerThanTwoSamplesIsNaN() {
    assertTrue(eventRateHz(count = 0, firstMs = 0, lastMs = 0).isNaN())
    assertTrue(eventRateHz(count = 1, firstMs = 5, lastMs = 5).isNaN())
    assertTrue(eventRateHz(count = 3, firstMs = 5, lastMs = 5).isNaN())
  }
}
