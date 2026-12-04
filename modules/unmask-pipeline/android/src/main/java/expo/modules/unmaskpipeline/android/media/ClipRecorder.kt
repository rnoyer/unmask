package expo.modules.unmaskpipeline.android.media

import android.graphics.Bitmap
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.StatFs
import android.util.Log
import expo.modules.unmaskpipeline.core.clips.ClipFiles
import expo.modules.unmaskpipeline.core.clips.ClipInfo
import expo.modules.unmaskpipeline.core.media.EncodedSample
import expo.modules.unmaskpipeline.core.media.SampleRingBuffer
import expo.modules.unmaskpipeline.core.media.Track
import expo.modules.unmaskpipeline.core.storage.selectClipsToDelete
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Encoded samples → pre-roll ring and/or the active clip (spec §6.1 ClipWriter).
 *
 * Encoder threads call [onSample]. Everything that touches a clip file runs on one writer thread,
 * in submission order, so a clip's samples, its start and its finish never race. A clip starts at
 * its first video keyframe (the ring snapshot's, or the next one the encoder makes); its timestamps
 * are rebased onto that keyframe.
 */
class ClipRecorder(
  private val clips: ClipFiles,
  private val requestKeyframe: () -> Unit,
  private val orientationDegrees: () -> Int,
  private val onKept: (ClipInfo) -> Unit,
) {
  private val lock = Any()
  private val writerThread = Executors.newSingleThreadExecutor { Thread(it, "UnmaskClipWriter") }
  @Volatile private var videoFormat: MediaFormat? = null
  @Volatile private var audioFormat: MediaFormat? = null

  /** Pre-roll ring; null while pre-roll is disabled. Guarded by [lock]. */
  private var ring: SampleRingBuffer? = null
  /** Guarded by [lock]; the writer thread owns its mutable fields. */
  private var active: ActiveClip? = null

  val activeId: String? get() = synchronized(lock) { active?.id }
  val isRecording: Boolean get() = synchronized(lock) { active != null }
  val preRollActive: Boolean get() = synchronized(lock) { ring != null }

  private class ActiveClip(val id: String, val partFile: java.io.File) {
    var writer: Mp4ClipWriter? = null
    var baseUs = -1L
    var lastPtsUs = 0L
    var startedAtWallMs = 0L
    var failed = false
    /** Samples held while waiting for the audio format (a clip started with the encoders). */
    val pending = ArrayList<EncodedSample>()
  }

  fun setPreRoll(enabled: Boolean, durationMs: Long) = synchronized(lock) {
    if (!enabled) {
      ring = null
    } else {
      val r = ring ?: SampleRingBuffer(durationMs * 1000).also { ring = it }
      r.maxDurationUs = durationMs * 1000
    }
  }

  fun onVideoFormat(format: MediaFormat) {
    videoFormat = format
  }

  fun onAudioFormat(format: MediaFormat) {
    audioFormat = format
  }

  fun onSample(sample: EncodedSample) = synchronized(lock) {
    ring?.add(sample)
    val clip = active ?: return@synchronized
    writerThread.execute { write(clip, sample) }
  }

  /** Ignored while a clip is recording. */
  fun startClip(includePreRoll: Boolean) = synchronized(lock) {
    if (active != null) {
      Log.w(TAG, "startClip ignored: ${active?.id} is recording")
      return@synchronized
    }
    val (id, part) = clips.newTemp(LocalDateTime.now())
    val clip = ActiveClip(id, part)
    active = clip
    val snapshot = if (includePreRoll) ring?.snapshot().orEmpty() else emptyList()
    if (snapshot.isEmpty()) requestKeyframe()
    writerThread.execute { snapshot.forEach { write(clip, it) } }
  }

  /** No-op when no clip is recording. */
  fun finishClip(keep: Boolean, reason: String) = synchronized(lock) {
    val clip = active ?: return@synchronized
    active = null
    writerThread.execute { finish(clip, keep, reason) }
  }

  /**
   * The video source changes (camera switch): finish a recording clip as "stopped" (kept) and drop
   * the pre-roll, whose samples belong to the old encoder.
   */
  fun resetForNewCamera() = synchronized(lock) {
    finishClip(keep = true, reason = "stopped")
    ring?.clear()
    videoFormat = null
  }

  /** Finishes a recording clip (kept, reason "stopped") and stops the writer thread. */
  fun shutdown() {
    finishClip(keep = true, reason = "stopped")
    writerThread.shutdown()
    writerThread.awaitTermination(10, TimeUnit.SECONDS)
  }

  // ---- writer thread ----

  private fun write(clip: ActiveClip, sample: EncodedSample) {
    if (clip.failed) return
    try {
      if (clip.writer == null) {
        if (clip.pending.isEmpty() && (sample.track != Track.VIDEO || !sample.isKeyframe)) return // wait for a keyframe
        val video = videoFormat ?: return
        val audio = audioFormat
        val first = clip.pending.firstOrNull() ?: sample
        if (audio == null && sample.ptsUs - first.ptsUs < AUDIO_FORMAT_WAIT_US) {
          clip.pending.add(sample) // the audio encoder has not reported its format yet
          return
        }
        clip.writer = Mp4ClipWriter(clip.partFile, video, audio, orientationDegrees())
        clip.baseUs = first.ptsUs
        val nowMonoUs = System.nanoTime() / 1000
        clip.startedAtWallMs = System.currentTimeMillis() - (nowMonoUs - first.ptsUs) / 1000
        val held = clip.pending.toList()
        clip.pending.clear()
        held.forEach { write(clip, it) }
      }
      val pts = sample.ptsUs - clip.baseUs
      if (pts < 0) return
      clip.writer!!.write(EncodedSample(sample.track, pts, sample.isKeyframe, sample.data))
      if (pts > clip.lastPtsUs) clip.lastPtsUs = pts
    } catch (e: Exception) {
      Log.e(TAG, "clip ${clip.id} write failed", e)
      clip.failed = true
    }
  }

  private fun finish(clip: ActiveClip, keep: Boolean, reason: String) {
    val ok = runCatching { clip.writer?.close() ?: false }.getOrDefault(false) && !clip.failed
    if (!keep || !ok) {
      if (keep) Log.w(TAG, "clip ${clip.id} not kept: nothing written or writer failed")
      clips.discard(clip.id)
      return
    }
    try {
      clips.keep(clip.id, ClipInfo(clip.id, clip.startedAtWallMs, clip.lastPtsUs / 1000, 0, reason))
      writeThumbnail(clip.id, clip.lastPtsUs / 2)
      guardStorage(clip.id)
      clips.list().firstOrNull { it.id == clip.id }?.let(onKept)
    } catch (e: Exception) {
      Log.e(TAG, "keeping clip ${clip.id} failed", e)
    }
  }

  private fun writeThumbnail(id: String, atUs: Long) {
    val file = clips.file(id) ?: return
    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(file.absolutePath)
      val frame: Bitmap = retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return
      clips.thumbnailTarget(id).outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 80, it) }
      frame.recycle()
    } catch (e: Exception) {
      Log.w(TAG, "thumbnail for $id failed", e)
    } finally {
      retriever.release()
    }
  }

  private fun guardStorage(keptId: String) {
    val free = StatFs(clips.dir.absolutePath).availableBytes
    for (id in selectClipsToDelete(clips.list(), free, protectedIds = setOfNotNull(activeId, keptId))) {
      Log.i(TAG, "storage guard: deleting $id")
      clips.delete(id)
    }
  }

  private companion object {
    const val TAG = "UnmaskClips"
    const val AUDIO_FORMAT_WAIT_US = 2_000_000L
  }
}
