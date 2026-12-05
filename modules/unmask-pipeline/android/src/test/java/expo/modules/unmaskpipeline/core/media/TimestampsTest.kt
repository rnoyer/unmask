package expo.modules.unmaskpipeline.core.media

import org.junit.Assert.assertEquals
import org.junit.Test

class TimestampsTest {
  private fun s(track: Track, pts: Long, key: Boolean = false) = EncodedSample(track, pts, key, ByteArray(3))

  @Test
  fun rebaseSubtractsAndDropsEarlier() {
    val input = listOf(
      s(Track.AUDIO, 4_990_000),
      s(Track.VIDEO, 5_000_000, key = true),
      s(Track.AUDIO, 5_010_000),
      s(Track.VIDEO, 5_066_666),
    )
    val out = rebase(input, 5_000_000)
    assertEquals(listOf(0L, 10_000L, 66_666L), out.map { it.ptsUs })
    assertEquals(listOf(Track.VIDEO, Track.AUDIO, Track.VIDEO), out.map { it.track })
    assertEquals(listOf(true, false, false), out.map { it.isKeyframe })
    // Payloads are shared, not copied.
    assertEquals(input[1].data, out[0].data)
  }

  @Test
  fun rebaseOfEmptyIsEmpty() {
    assertEquals(emptyList<EncodedSample>(), rebase(emptyList(), 0))
  }
}
