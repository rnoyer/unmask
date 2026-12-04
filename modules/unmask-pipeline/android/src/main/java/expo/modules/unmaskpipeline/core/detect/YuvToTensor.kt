package expo.modules.unmaskpipeline.core.detect

import java.nio.ByteBuffer

private const val PAD = 114f / 255f

/**
 * YUV_420_888 camera frame → letterboxed model input: planar CHW float RGB 0–1, [inputSize]²,
 * nearest-neighbour, pad 114/255 (Ultralytics' letterbox colour).
 *
 * [rotationDegrees] (ImageProxy `imageInfo.rotationDegrees`, clockwise) is applied, so the input is
 * upright and the letterbox is computed on the rotated size. Each output pixel samples the source
 * pixel under its centre, which keeps it consistent with the float [Letterbox] used for decoding.
 * The Y plane has pixel stride 1; U and V share [uvRowStride]/[uvPixelStride]. Buffers are read
 * with absolute indices (their positions are not changed). BT.601 full-range conversion.
 */
fun yuv420ToChw(
  y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, width: Int, height: Int,
  yRowStride: Int, uvRowStride: Int, uvPixelStride: Int, rotationDegrees: Int,
  inputSize: Int, out: FloatArray,
) {
  require(out.size >= 3 * inputSize * inputSize) { "out too small" }
  val rotated = rotationDegrees == 90 || rotationDegrees == 270
  val rw = if (rotated) height else width
  val rh = if (rotated) width else height
  val lb = computeLetterbox(rw, rh, inputSize)
  // Rotated-frame column/row under each output column/row; -1 = padding.
  val rxOf = IntArray(inputSize) { o -> sourceIndex(o, lb.padX, lb.scale, rw) }
  val ryOf = IntArray(inputSize) { o -> sourceIndex(o, lb.padY, lb.scale, rh) }
  val plane = inputSize * inputSize
  for (oy in 0 until inputSize) {
    val ry = ryOf[oy]
    for (ox in 0 until inputSize) {
      val idx = oy * inputSize + ox
      val rx = rxOf[ox]
      if (rx < 0 || ry < 0) {
        out[idx] = PAD
        out[plane + idx] = PAD
        out[2 * plane + idx] = PAD
        continue
      }
      val sx: Int
      val sy: Int
      when (rotationDegrees) {
        90 -> { sx = ry; sy = height - 1 - rx }
        180 -> { sx = width - 1 - rx; sy = height - 1 - ry }
        270 -> { sx = width - 1 - ry; sy = rx }
        else -> { sx = rx; sy = ry }
      }
      val luma = (y.get(sy * yRowStride + sx).toInt() and 0xFF).toFloat()
      val uvIndex = (sy / 2) * uvRowStride + (sx / 2) * uvPixelStride
      val cb = (u.get(uvIndex).toInt() and 0xFF) - 128f
      val cr = (v.get(uvIndex).toInt() and 0xFF) - 128f
      out[idx] = ((luma + 1.402f * cr) / 255f).coerceIn(0f, 1f)
      out[plane + idx] = ((luma - 0.344136f * cb - 0.714136f * cr) / 255f).coerceIn(0f, 1f)
      out[2 * plane + idx] = ((luma + 1.772f * cb) / 255f).coerceIn(0f, 1f)
    }
  }
}

private fun sourceIndex(o: Int, pad: Float, scale: Float, size: Int): Int {
  val f = (o + 0.5f - pad) / scale
  return if (f < 0f || f >= size) -1 else f.toInt()
}
