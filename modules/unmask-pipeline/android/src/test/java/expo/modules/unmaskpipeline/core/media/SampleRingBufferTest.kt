package expo.modules.unmaskpipeline.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleRingBufferTest {
  private val videoBytes = 1000
  private val audioBytes = 100

  /** Video 15 fps, keyframe every 15 frames (1 s); audio every 23 220 µs; added in pts order. */
  private fun samples(untilUs: Long): List<EncodedSample> {
    val video = generateSequence(0) { it + 1 }
      .map { i -> EncodedSample(Track.VIDEO, i * 1_000_000L / 15, i % 15 == 0, ByteArray(videoBytes)) }
      .takeWhile { it.ptsUs < untilUs }
    val audio = generateSequence(0L) { it + 23_220 }
      .takeWhile { it < untilUs }
      .map { EncodedSample(Track.AUDIO, it, true, ByteArray(audioBytes)) }
    return (video + audio).sortedBy { it.ptsUs }.toList()
  }

  private fun filled(): SampleRingBuffer =
    SampleRingBuffer(10_000_000).apply { samples(12_000_000).forEach(::add) }

  private fun List<EncodedSample>.videoSpanUs(): Long {
    val video = filter { it.track == Track.VIDEO }
    return video.last().ptsUs - first().ptsUs
  }

  @Test
  fun snapshotStartsAtKeyframe() {
    val first = filled().snapshot().first()
    assertEquals(Track.VIDEO, first.track)
    assertTrue(first.isKeyframe)
  }

  @Test
  fun coversAtLeastMaxDuration() {
    val span = filled().snapshot().videoSpanUs()
    assertTrue("span $span", span >= 10_000_000 && span < 11_000_000)
  }

  @Test
  fun audioAlignedToFirstKeyframe() {
    val snapshot = filled().snapshot()
    val keyPts = snapshot.first().ptsUs
    assertTrue(snapshot.filter { it.track == Track.AUDIO }.all { it.ptsUs >= keyPts })
    assertTrue(snapshot.any { it.track == Track.AUDIO })
  }

  @Test
  fun snapshotIsOrderedByPts() {
    val pts = filled().snapshot().map { it.ptsUs }
    assertEquals(pts.sorted(), pts)
  }

  @Test
  fun audioBeforeTheFirstKeyframeIsLeftOut() {
    // Audio starts before video (the first keyframe is at 0.5 s): the snapshot drops that audio.
    val buffer = SampleRingBuffer(10_000_000)
    buffer.add(EncodedSample(Track.AUDIO, 0, true, ByteArray(audioBytes)))
    buffer.add(EncodedSample(Track.AUDIO, 300_000, true, ByteArray(audioBytes)))
    buffer.add(EncodedSample(Track.VIDEO, 500_000, true, ByteArray(videoBytes)))
    buffer.add(EncodedSample(Track.AUDIO, 520_000, true, ByteArray(audioBytes)))
    assertEquals(listOf(500_000L, 520_000L), buffer.snapshot().map { it.ptsUs })
  }

  @Test
  fun emptyBeforeFirstKeyframe() {
    val buffer = SampleRingBuffer(10_000_000)
    (1 until 10).forEach { buffer.add(EncodedSample(Track.VIDEO, it * 66_666L, false, ByteArray(videoBytes))) }
    assertTrue(buffer.snapshot().isEmpty())
  }

  @Test
  fun shrinkMaxDurationEvictsOnNextAdd() {
    val buffer = filled()
    buffer.maxDurationUs = 2_000_000
    buffer.add(EncodedSample(Track.VIDEO, 12_000_000, true, ByteArray(videoBytes)))
    val span = buffer.snapshot().videoSpanUs()
    assertTrue("span $span", span >= 2_000_000 && span < 3_000_000)
  }

  @Test
  fun sizeBytesTracksContent() {
    val buffer = filled()
    assertEquals(buffer.snapshot().sumOf { it.data.size.toLong() }, buffer.sizeBytes)
    val before = buffer.sizeBytes
    buffer.add(EncodedSample(Track.AUDIO, 12_000_000, true, ByteArray(audioBytes)))
    assertEquals(before + audioBytes, buffer.sizeBytes)
    buffer.clear()
    assertEquals(0L, buffer.sizeBytes)
    assertTrue(buffer.snapshot().isEmpty())
  }
}
