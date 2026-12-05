package expo.modules.unmaskpipeline.core.clips

import java.io.File
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipFilesTest {
  @get:Rule val tmp = TemporaryFolder()

  private val at = LocalDateTime.of(2026, 11, 30, 14, 25, 1)

  private fun clips() = ClipFiles(tmp.newFolder("clips"))

  private fun ClipFiles.keptClip(now: LocalDateTime, startedAt: Long, bytes: Int = 10): String {
    val (id, part) = newTemp(now)
    part.writeBytes(ByteArray(bytes))
    keep(id, ClipInfo(id, startedAt, 1500, 0, "new_bag"))
    return id
  }

  @Test
  fun newTempIdFormatAndCollisionSuffix() {
    val clips = clips()
    val (id1, f1) = clips.newTemp(at)
    val (id2, f2) = clips.newTemp(at)
    val (id3, _) = clips.newTemp(at)
    assertEquals("20261130-142501", id1)
    assertEquals("20261130-142501-2", id2)
    assertEquals("20261130-142501-3", id3)
    assertEquals("20261130-142501.mp4.part", f1.name)
    assertEquals("20261130-142501-2.mp4.part", f2.name)
  }

  @Test
  fun collisionWithAKeptClipAlsoGetsASuffix() {
    val clips = clips()
    clips.keptClip(at, 1)
    assertEquals("20261130-142501-2", clips.newTemp(at).first)
  }

  @Test
  fun keepRenamesAndIndexes() {
    val clips = clips()
    val (id, part) = clips.newTemp(at)
    part.writeBytes(ByteArray(1234))
    clips.keep(id, ClipInfo(id, 1_764_512_701_000, 15_000, 0, "new_bag"))
    assertFalse(part.exists())
    val mp4 = File(clips.dir, "$id.mp4")
    assertTrue(mp4.exists())
    assertEquals(mp4, clips.file(id))
    val json = JSONObject(File(clips.dir, "$id.json").readText())
    assertEquals(id, json.getString("id"))
    assertEquals("new_bag", json.getString("reason"))
    // sizeBytes is the real file size.
    assertEquals(ClipInfo(id, 1_764_512_701_000, 15_000, 1234, "new_bag"), clips.list().single())
  }

  @Test
  fun discardDeletesPart() {
    val clips = clips()
    val (id, part) = clips.newTemp(at)
    part.writeBytes(ByteArray(10))
    clips.discard(id)
    assertFalse(part.exists())
    assertTrue(clips.dir.listFiles()!!.isEmpty())
    assertTrue(clips.list().isEmpty())
  }

  @Test
  fun listNewestFirst() {
    val clips = clips()
    val older = clips.keptClip(at, startedAt = 1_000)
    val newer = clips.keptClip(at.plusMinutes(5), startedAt = 2_000)
    clips.newTemp(at.plusMinutes(9)) // a clip being written is not listed
    assertEquals(listOf(newer, older), clips.list().map { it.id })
  }

  @Test
  fun deleteRemovesAllFiles() {
    val clips = clips()
    val id = clips.keptClip(at, 1)
    File(clips.dir, "$id.jpg").writeBytes(ByteArray(5))
    assertEquals(File(clips.dir, "$id.jpg"), clips.thumbnail(id))
    assertTrue(clips.delete(id))
    assertTrue(clips.dir.listFiles()!!.isEmpty())
    assertNull(clips.file(id))
    assertNull(clips.thumbnail(id))
    assertFalse(clips.delete(id))
  }

  @Test
  fun idsThatAreNotClipIdsAreRejected() {
    // Ids come from HTTP paths: nothing outside files/clips/ may be reached.
    val clips = clips()
    File(clips.dir.parentFile, "secret.mp4").writeText("x")
    File(clips.dir.parentFile, "secret.json").writeText("{}")
    for (bad in listOf("../secret", "..", "", "20261130-142501/../../secret", "a.mp4")) {
      assertNull(bad, clips.file(bad))
      assertNull(bad, clips.thumbnail(bad))
      assertFalse(bad, clips.delete(bad))
    }
    assertTrue(File(clips.dir.parentFile, "secret.mp4").exists())
  }

  @Test
  fun unreadableSidecarIsSkipped() {
    val clips = clips()
    val id = clips.keptClip(at, 1)
    File(clips.dir, "20261130-000000.json").writeText("not json")
    assertEquals(listOf(id), clips.list().map { it.id })
  }

  @Test
  fun orphanPartsFromACrashAreDeleted() {
    // Review #7: a .part left by a kill is never listed nor counted by the storage guard.
    val clips = clips()
    val kept = clips.keptClip(at, 1)
    val (_, orphan) = clips.newTemp(at.plusMinutes(1))
    orphan.writeBytes(ByteArray(10))
    assertEquals(1, clips.deleteOrphanParts())
    assertFalse(orphan.exists())
    assertEquals(listOf(kept), clips.list().map { it.id })
  }
}
