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
}
