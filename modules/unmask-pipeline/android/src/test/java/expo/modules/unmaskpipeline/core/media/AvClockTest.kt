package expo.modules.unmaskpipeline.core.media

import org.junit.Assert.assertEquals
import org.junit.Test

class AvClockTest {
  @Test
  fun audioFrameTimeFromTimestamp() {
    // AudioTimestamp says frame 44_100 was captured at monotonic 10 s; frame 88_200 is 1 s later.
    assertEquals(11_000_000L, audioFramePtsUs(framePosition = 88_200, tsFramePosition = 44_100, tsNanoTime = 10_000_000_000, sampleRate = 44_100))
    // Frames before the timestamp's frame work too.
    assertEquals(9_500_000L, audioFramePtsUs(22_050, 44_100, 10_000_000_000, 44_100))
  }

  @Test
  fun videoBoottimeIsShiftedToMonotonic() {
    // Camera timestamps on CLOCK_BOOTTIME (SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) run ahead of
    // CLOCK_MONOTONIC by the time spent in deep sleep: bootMinusMonoUs.
    assertEquals(5_000_000L, videoPtsToMonotonicUs(8_000_000, cameraUsesBoottime = true, bootMinusMonoUs = 3_000_000))
    assertEquals(8_000_000L, videoPtsToMonotonicUs(8_000_000, cameraUsesBoottime = false, bootMinusMonoUs = 3_000_000))
  }

  @Test
  fun videoTimebaseIsDetectedFromAFrameNotTheCharacteristic() {
    // A50 (2026-12-04): SENSOR_INFO_TIMESTAMP_SOURCE says REALTIME, yet encoder-surface pts are
    // MONOTONIC. After 6144 s of deep sleep, trusting the characteristic put video 6144 s early.
    val mono = 25_826_000_000L
    val boot = mono + 6_144_000_000L
    // A frame captured ~100 ms ago, on either clock.
    assertEquals(false, ptsAreBoottime(mono - 100_000, nowMonoUs = mono, nowBootUs = boot))
    assertEquals(true, ptsAreBoottime(boot - 100_000, nowMonoUs = mono, nowBootUs = boot))
    // No deep sleep yet: both clocks agree, and either answer gives the same pts.
    assertEquals(false, ptsAreBoottime(mono - 100_000, nowMonoUs = mono, nowBootUs = mono))
  }
}
