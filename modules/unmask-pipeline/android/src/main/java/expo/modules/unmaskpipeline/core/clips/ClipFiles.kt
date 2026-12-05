package expo.modules.unmaskpipeline.core.clips

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONObject

data class ClipInfo(val id: String, val startedAt: Long, val durationMs: Long, val sizeBytes: Long, val reason: String)

/**
 * Clip storage in app-private `files/clips/` (spec §6.1, §6.3.1):
 * `<id>.mp4.part` while recording, then `<id>.mp4` + `<id>.json` sidecar (+ `<id>.jpg` thumbnail).
 * Ids are `yyyyMMdd-HHmmss` local time, with `-2`, `-3`… on collision. Ids arriving from HTTP are
 * checked against that format, so no other file can be reached.
 */
class ClipFiles(val dir: File) {
  init {
    dir.mkdirs()
  }

  @Synchronized
  fun newTemp(now: LocalDateTime): Pair<String, File> {
    val base = now.format(ID_FORMAT)
    var n = 1
    while (true) {
      val id = if (n == 1) base else "$base-$n"
      val part = part(id)
      if (!taken(id) && part.createNewFile()) return id to part
      n++
    }
  }

  /** Renames `.part` to `.mp4` and writes the sidecar; `sizeBytes` is taken from the file. */
  @Synchronized
  fun keep(id: String, info: ClipInfo) {
    val mp4 = mp4(id)
    check(part(id).renameTo(mp4)) { "cannot rename ${part(id)}" }
    val json = JSONObject()
      .put("id", id)
      .put("startedAt", info.startedAt)
      .put("durationMs", info.durationMs)
      .put("sizeBytes", mp4.length())
      .put("reason", info.reason)
    val tmp = File(dir, "$id.json.tmp")
    tmp.writeText(json.toString())
    check(tmp.renameTo(sidecar(id))) { "cannot write sidecar for $id" }
  }

  /** Deletes `.part` files left by a crash or kill; call before any clip starts. Returns the count. */
  @Synchronized
  fun deleteOrphanParts(): Int =
    (dir.listFiles { f -> f.name.endsWith(".mp4.part") } ?: emptyArray()).count { it.delete() }

  @Synchronized
  fun discard(id: String) {
    if (isId(id)) part(id).delete()
  }

  /** Kept clips, newest first. Unreadable sidecars are skipped. */
  fun list(): List<ClipInfo> =
    (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
      .mapNotNull { f -> runCatching { parse(JSONObject(f.readText())) }.getOrNull() }
      .sortedWith(compareByDescending<ClipInfo> { it.startedAt }.thenByDescending { it.id })

  @Synchronized
  fun delete(id: String): Boolean {
    if (!isId(id)) return false
    var any = false
    for (f in listOf(mp4(id), sidecar(id), jpg(id))) if (f.delete()) any = true
    return any
  }

  fun file(id: String): File? = if (isId(id)) mp4(id).takeIf { it.isFile } else null

  fun thumbnail(id: String): File? = if (isId(id)) jpg(id).takeIf { it.isFile } else null

  /** Where the thumbnail for [id] is written. */
  fun thumbnailTarget(id: String): File {
    require(isId(id)) { "bad clip id" }
    return jpg(id)
  }

  private fun taken(id: String) = mp4(id).exists() || sidecar(id).exists()
  private fun part(id: String) = File(dir, "$id.mp4.part")
  private fun mp4(id: String) = File(dir, "$id.mp4")
  private fun sidecar(id: String) = File(dir, "$id.json")
  private fun jpg(id: String) = File(dir, "$id.jpg")

  private fun parse(j: JSONObject) = ClipInfo(
    id = j.getString("id").also { require(isId(it)) },
    startedAt = j.getLong("startedAt"),
    durationMs = j.getLong("durationMs"),
    sizeBytes = j.getLong("sizeBytes"),
    reason = j.getString("reason"),
  )

  companion object {
    private val ID_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val ID_PATTERN = Regex("""\d{8}-\d{6}(-\d+)?""")

    fun isId(id: String) = ID_PATTERN.matches(id)
  }
}
