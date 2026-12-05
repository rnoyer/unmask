package expo.modules.unmaskpipeline.core.media

/**
 * Shifts samples so [baseUs] becomes 0 (a clip starts at its first video keyframe, spec §6.1) and
 * drops samples before it. Payloads are shared, not copied.
 */
fun rebase(samples: List<EncodedSample>, baseUs: Long): List<EncodedSample> =
  samples.filter { it.ptsUs >= baseUs }.map { EncodedSample(it.track, it.ptsUs - baseUs, it.isKeyframe, it.data) }
