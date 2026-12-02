package expo.modules.unmaskpipeline.core

import kotlin.math.ceil

/** Collects latency samples (ms); mean and nearest-rank p95. Not thread-safe. */
class LatencyStats {
  private val samples = ArrayList<Double>()

  val count: Int get() = samples.size

  fun add(ms: Double) {
    samples.add(ms)
  }

  fun mean(): Double = if (samples.isEmpty()) Double.NaN else samples.sum() / samples.size

  fun p95(): Double {
    if (samples.isEmpty()) return Double.NaN
    val sorted = samples.sorted()
    val rank = ceil(0.95 * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
  }
}
