package expo.modules.unmaskpipeline.core.media

/**
 * One media clock for both tracks: CLOCK_MONOTONIC µs (`System.nanoTime`), as AudioRecord's
 * `TIMEBASE_MONOTONIC` timestamps use (review minor #10: the S1 spike rebased each track on its
 * own first-sample arrival time instead).
 */
fun audioFramePtsUs(framePosition: Long, tsFramePosition: Long, tsNanoTime: Long, sampleRate: Int): Long =
  (tsNanoTime + (framePosition - tsFramePosition) * 1_000_000_000L / sampleRate) / 1000

/**
 * Encoder pts from the camera surface follow the sensor timestamp source: BOOTTIME when
 * `SENSOR_INFO_TIMESTAMP_SOURCE == REALTIME`, otherwise (UNKNOWN) MONOTONIC in practice.
 * [bootMinusMonoUs] = `elapsedRealtimeNanos − nanoTime`, in µs, sampled at pipeline start.
 */
fun videoPtsToMonotonicUs(ptsUs: Long, cameraUsesBoottime: Boolean, bootMinusMonoUs: Long): Long =
  if (cameraUsesBoottime) ptsUs - bootMinusMonoUs else ptsUs
