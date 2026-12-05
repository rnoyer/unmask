package expo.modules.unmaskpipeline.core.media

enum class Track { VIDEO, AUDIO }

/** One encoded access unit as MediaCodec produced it. [ptsUs] is `BufferInfo.presentationTimeUs`. */
class EncodedSample(val track: Track, val ptsUs: Long, val isKeyframe: Boolean, val data: ByteArray)
