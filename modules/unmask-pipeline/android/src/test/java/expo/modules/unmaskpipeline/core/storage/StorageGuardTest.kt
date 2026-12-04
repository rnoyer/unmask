package expo.modules.unmaskpipeline.core.storage

import expo.modules.unmaskpipeline.core.clips.ClipInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageGuardTest {
  private val gb = 1L shl 30
  private fun clip(id: String, startedAt: Long, size: Long) = ClipInfo(id, startedAt, 1000, size, "new_bag")

  // Newest first, as ClipFiles.list() returns them.
  private val clips = listOf(
    clip("c", 3_000, 300L shl 20),
    clip("b", 2_000, 300L shl 20),
    clip("a", 1_000, 300L shl 20),
  )

  @Test
  fun storageGuardDeletesOldestUntilFloor() {
    // 500 MB free: needs 524 MB more → two 300 MB clips, oldest first.
    assertEquals(listOf("a", "b"), selectClipsToDelete(clips, freeBytes = 500L shl 20, activeId = null))
  }

  @Test
  fun storageGuardSkipsActiveClip() {
    assertEquals(listOf("b", "c"), selectClipsToDelete(clips, freeBytes = 500L shl 20, activeId = "a"))
  }

  @Test
  fun storageGuardNoopWhenEnoughSpace() {
    assertEquals(emptyList<String>(), selectClipsToDelete(clips, freeBytes = gb, activeId = null))
    assertEquals(emptyList<String>(), selectClipsToDelete(clips, freeBytes = 5 * gb, activeId = null))
  }

  @Test
  fun storageGuardDeletesAllItCanWhenNotEnough() {
    assertEquals(listOf("a", "b", "c"), selectClipsToDelete(clips, freeBytes = 0, activeId = null))
  }
}
