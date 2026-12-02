package expo.modules.unmaskpipeline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyStatsTest {
  @Test
  fun emptyIsNaN() {
    val s = LatencyStats()
    assertEquals(0, s.count)
    assertTrue(s.mean().isNaN())
    assertTrue(s.p95().isNaN())
  }

  @Test
  fun meanAndNearestRankP95() {
    val s = LatencyStats()
    // 1..100 inserted in reverse: nearest-rank p95 = ceil(0.95 * 100) = 95th smallest = 95.
    for (v in 100 downTo 1) s.add(v.toDouble())
    assertEquals(100, s.count)
    assertEquals(50.5, s.mean(), 1e-9)
    assertEquals(95.0, s.p95(), 1e-9)
  }

  @Test
  fun p95OfSmallSampleIsItsMaxOrNearIt() {
    val s = LatencyStats()
    listOf(10.0, 30.0, 20.0).forEach(s::add)
    assertEquals(30.0, s.p95(), 1e-9) // ceil(0.95 * 3) = 3rd smallest
    assertEquals(20.0, s.mean(), 1e-9)
  }
}
