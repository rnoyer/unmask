package expo.modules.unmaskpipeline.core.media

/**
 * One media clock for both tracks: CLOCK_MONOTONIC µs (`System.nanoTime`), as AudioRecord's
 * `TIMEBASE_MONOTONIC` timestamps use (review minor #10: the S1 spike rebased each track on its
 * own first-sample arrival time instead).
 */
fun audioFramePtsUs(framePosition: Long, tsFramePosition: Long, tsNanoTime: Long, sampleRate: Int): Long =
  (tsNanoTime + (framePosition - tsFramePosition) * 1_000_000_000L / sampleRate) / 1000

/**
 * Whether encoder pts from the camera surface are on CLOCK_BOOTTIME rather than CLOCK_MONOTONIC:
 * the clock a just-encoded frame is closer to. `SENSOR_INFO_TIMESTAMP_SOURCE` can't be trusted
 * for this (the A50 reports REALTIME but its surface pts are MONOTONIC); CameraX's VideoCapture
 * detects the time base from a frame the same way. The clocks only differ by the deep-sleep time
 * since boot; when they agree, either answer gives the same pts.
 */
fun ptsAreBoottime(ptsUs: Long, nowMonoUs: Long, nowBootUs: Long): Boolean =
  kotlin.math.abs(nowBootUs - ptsUs) < kotlin.math.abs(nowMonoUs - ptsUs)

/** [bootMinusMonoUs] = `elapsedRealtimeNanos − nanoTime`, in µs. */
fun videoPtsToMonotonicUs(ptsUs: Long, cameraUsesBoottime: Boolean, bootMinusMonoUs: Long): Long =
  if (cameraUsesBoottime) ptsUs - bootMinusMonoUs else ptsUs
