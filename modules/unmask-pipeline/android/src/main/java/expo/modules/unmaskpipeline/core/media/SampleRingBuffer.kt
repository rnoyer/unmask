package expo.modules.unmaskpipeline.core.media

/**
 * Time-bounded buffer of encoded video + audio samples for pre-roll (spec §6.1).
 *
 * Eviction, after every [add]: while there is a second video keyframe K2 with
 * `K2.ptsUs ≤ newestVideoPts − maxDurationUs`, everything with `ptsUs < K2.ptsUs` is dropped. The
 * buffer therefore always covers at least [maxDurationUs] of video and starts at a keyframe.
 *
 * Thread-safe: the video and audio encoders add from their own threads. Samples arriving slightly
 * out of order across tracks are inserted in pts order.
 */
class SampleRingBuffer(maxDurationUs: Long) {
  @Volatile var maxDurationUs: Long = maxDurationUs

  private val samples = ArrayDeque<EncodedSample>()
  private val keyframePts = ArrayDeque<Long>()
  private var newestVideoPts = Long.MIN_VALUE
  private var bytes = 0L

  val sizeBytes: Long
    get() = synchronized(this) { bytes }

  @Synchronized
  fun add(sample: EncodedSample) {
    insertInOrder(sample)
    bytes += sample.data.size
    if (sample.track == Track.VIDEO) {
      newestVideoPts = maxOf(newestVideoPts, sample.ptsUs)
      if (sample.isKeyframe) insertKeyframe(sample.ptsUs)
    }
    evict()
  }

  /** Ordered by pts, starting at the first video keyframe; empty if there is none yet. */
  @Synchronized
  fun snapshot(): List<EncodedSample> {
    val start = keyframePts.firstOrNull() ?: return emptyList()
    return samples
      .filter { it.ptsUs >= start }
      // At equal pts the video sample comes first, so the snapshot starts with the keyframe.
      .sortedWith(compareBy<EncodedSample> { it.ptsUs }.thenBy { if (it.track == Track.VIDEO) 0 else 1 })
  }

  @Synchronized
  fun clear() {
    samples.clear()
    keyframePts.clear()
    newestVideoPts = Long.MIN_VALUE
    bytes = 0
  }

  private fun evict() {
    val limit = newestVideoPts - maxDurationUs
    while (keyframePts.size >= 2 && keyframePts[1] <= limit) {
      val cut = keyframePts[1]
      while (samples.isNotEmpty() && samples.first().ptsUs < cut) bytes -= samples.removeFirst().data.size
      keyframePts.removeFirst()
    }
  }

  private fun insertInOrder(sample: EncodedSample) {
    var i = samples.size
    while (i > 0 && samples[i - 1].ptsUs > sample.ptsUs) i--
    samples.add(i, sample)
  }

  private fun insertKeyframe(pts: Long) {
    var i = keyframePts.size
    while (i > 0 && keyframePts[i - 1] > pts) i--
    keyframePts.add(i, pts)
  }
}
