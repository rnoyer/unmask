package expo.modules.unmaskpipeline.core.storage

import expo.modules.unmaskpipeline.core.clips.ClipInfo

/**
 * Spec §6.3 storage guard: below [minFreeBytes] free, delete the oldest clips until the floor is
 * reached (or nothing is left). [protectedIds] are never chosen: the clip being written and the
 * one just kept (the newest evidence survives even when the floor can't be reached).
 */
fun selectClipsToDelete(
  clips: List<ClipInfo>,
  freeBytes: Long,
  minFreeBytes: Long = 1L shl 30,
  protectedIds: Set<String>,
): List<String> {
  var free = freeBytes
  val chosen = ArrayList<String>()
  for (clip in clips.sortedWith(compareBy<ClipInfo> { it.startedAt }.thenBy { it.id })) {
    if (free >= minFreeBytes) break
    if (clip.id in protectedIds) continue
    chosen.add(clip.id)
    free += clip.sizeBytes
  }
  return chosen
}
