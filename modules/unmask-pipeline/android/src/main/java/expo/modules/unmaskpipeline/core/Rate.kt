package expo.modules.unmaskpipeline.core

/**
 * Event rate measured between the first and last event: (count − 1) intervals over the time
 * between them. Start-up delay before the first event does not lower it. NaN under 2 events.
 */
fun eventRateHz(count: Int, firstMs: Long, lastMs: Long): Double =
  if (count < 2 || lastMs <= firstMs) Double.NaN else (count - 1) / ((lastMs - firstMs) / 1000.0)
