package expo.modules.unmaskpipeline.android.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import expo.modules.unmaskpipeline.core.media.EncodedSample
import expo.modules.unmaskpipeline.core.media.Track
import java.io.File
import java.nio.ByteBuffer

/**
 * Writes encoded samples to an MP4 (video + optional audio track) with MediaMuxer.
 *
 * Timestamps must already share one clock and be rebased (see `rebase`). The first video sample
 * written must be a keyframe: video before it is dropped, and so is audio, so the clip starts
 * on a picture. Per-track timestamps must not go backwards (MediaMuxer rejects that); a late
 * sample is dropped rather than failing the clip. Not thread-safe: call from one thread.
 */
class Mp4ClipWriter(
  file: File,
  videoFormat: MediaFormat,
  audioFormat: MediaFormat?,
  /** Display rotation tag (0, 90, 180, 270), e.g. CameraX `rotationDegrees`. */
  orientationDegrees: Int = 0,
) {
  private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
  private val videoTrack = muxer.addTrack(videoFormat)
  private val audioTrack = audioFormat?.let { muxer.addTrack(it) }
  private val info = MediaCodec.BufferInfo()
  private var started = false
  private var sawKeyframe = false
  private var lastVideoPts = Long.MIN_VALUE
  private var lastAudioPts = Long.MIN_VALUE
  private var closed = false

  var writtenSamples = 0
    private set
  var droppedSamples = 0
    private set

  init {
    muxer.setOrientationHint(orientationDegrees)
    muxer.start()
    started = true
  }

  fun write(sample: EncodedSample) {
    check(!closed) { "writer closed" }
    if (!sawKeyframe) {
      if (sample.track != Track.VIDEO || !sample.isKeyframe) {
        droppedSamples++
        return
      }
      sawKeyframe = true
    }
    val track = when (sample.track) {
      Track.VIDEO -> videoTrack
      Track.AUDIO -> audioTrack ?: run { droppedSamples++; return }
    }
    val last = if (sample.track == Track.VIDEO) lastVideoPts else lastAudioPts
    if (sample.ptsUs < 0 || sample.ptsUs < last) {
      droppedSamples++
      return
    }
    if (sample.track == Track.VIDEO) lastVideoPts = sample.ptsUs else lastAudioPts = sample.ptsUs
    info.set(0, sample.data.size, sample.ptsUs, if (sample.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
    muxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info)
    writtenSamples++
  }

  /** Finishes the file. A clip with no samples cannot be finalised; the caller discards it. */
  fun close(): Boolean {
    if (closed) return writtenSamples > 0
    closed = true
    var ok = writtenSamples > 0
    try {
      if (started) muxer.stop()
    } catch (e: IllegalStateException) {
      Log.w(TAG, "muxer stop failed (written=$writtenSamples)", e)
      ok = false
    } finally {
      muxer.release()
    }
    return ok
  }

  private companion object {
    const val TAG = "UnmaskMp4Writer"
  }
}
