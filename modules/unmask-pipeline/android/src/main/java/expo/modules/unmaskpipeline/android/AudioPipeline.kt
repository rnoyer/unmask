package expo.modules.unmaskpipeline.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import expo.modules.unmaskpipeline.core.media.EncodedSample
import expo.modules.unmaskpipeline.core.media.Track
import expo.modules.unmaskpipeline.core.media.audioFramePtsUs

/**
 * Mic → AAC-LC mono 44.1 kHz 64 kbit/s on its own thread (spec §6.1). Timestamps are on the
 * shared monotonic media clock (AudioRecord TIMEBASE_MONOTONIC). The loop never blocks on encoder
 * output (S1 finding: blocking starved AudioRecord and lost half the audio).
 */
class AudioPipeline(
  private val onFormat: (MediaFormat) -> Unit,
  private val onSample: (EncodedSample) -> Unit,
) {
  private val sampleRate = 44_100
  @Volatile private var running = false
  private var thread: Thread? = null

  fun start() {
    if (thread != null) return
    running = true
    thread = Thread(::loop, "UnmaskAudio").apply { start() }
  }

  /** Drains the encoder (end of stream) and joins the thread. */
  fun stop() {
    running = false
    thread?.join(3000)
    thread = null
  }

  @SuppressLint("MissingPermission") // checked before the pipeline starts
  private fun loop() {
    val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    var record: AudioRecord? = null
    var codec: MediaCodec? = null
    try {
      record = AudioRecord(
        MediaRecorder.AudioSource.CAMCORDER, sampleRate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, minBuf * 4,
      )
      val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 4)
      }
      codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
      }
      record.startRecording()
      encode(record, codec)
    } catch (e: Exception) {
      Log.e(TAG, "audio pipeline failed", e)
    } finally {
      runCatching { record?.stop() }
      record?.release()
      runCatching { codec?.stop() }
      codec?.release()
    }
  }

  private fun encode(record: AudioRecord, codec: MediaCodec) {
    val ts = AudioTimestamp()
    val info = MediaCodec.BufferInfo()
    var framesRead = 0L
    var fallbackAnchorNs = -1L // when no AudioTimestamp: nanoTime of frame 0
    var inputDone = false
    var eosQueuedNs = 0L
    while (true) {
      if (!inputDone) {
        val inIndex = codec.dequeueInputBuffer(10_000)
        if (inIndex >= 0) {
          val buf = codec.getInputBuffer(inIndex)!!
          val ptsUs = if (record.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
            audioFramePtsUs(framesRead, ts.framePosition, ts.nanoTime, sampleRate)
          } else {
            if (fallbackAnchorNs < 0) fallbackAnchorNs = System.nanoTime()
            (fallbackAnchorNs + framesRead * 1_000_000_000L / sampleRate) / 1000
          }
          if (!running) {
            codec.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
            eosQueuedNs = System.nanoTime()
          } else {
            buf.clear()
            val read = record.read(buf, buf.capacity())
            if (read > 0) {
              codec.queueInputBuffer(inIndex, 0, read, ptsUs, 0)
              framesRead += read / 2
            } else {
              codec.queueInputBuffer(inIndex, 0, 0, ptsUs, 0)
            }
          }
        }
      }
      while (true) {
        val out = codec.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
        if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
          if (!inputDone) break
          if (System.nanoTime() - eosQueuedNs > 2_000_000_000L) return // encoder never signalled EOS
          continue
        }
        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          onFormat(codec.outputFormat)
          continue
        }
        if (out < 0) continue
        val buffer = codec.getOutputBuffer(out)
        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        if (buffer != null && info.size > 0 && !isConfig) {
          val bytes = ByteArray(info.size)
          buffer.position(info.offset)
          buffer.get(bytes)
          onSample(EncodedSample(Track.AUDIO, info.presentationTimeUs, true, bytes))
        }
        codec.releaseOutputBuffer(out, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
      }
    }
  }

  private companion object {
    const val TAG = "UnmaskAudio"
  }
}
