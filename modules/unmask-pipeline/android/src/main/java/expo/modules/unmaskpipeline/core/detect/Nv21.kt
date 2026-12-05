package expo.modules.unmaskpipeline.core.detect

import java.nio.ByteBuffer

/**
 * YUV_420_888 planes → NV21 (Y then interleaved V,U), rotated clockwise by [rotationDegrees], for
 * `YuvImage.compressToJpeg` (MJPEG preview). Rotating here keeps the preview in the same upright
 * frame as the detections' boxes. Returns (width, height, bytes) of the rotated image.
 * Width and height must be even.
 */
fun yuv420ToNv21(
  y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, width: Int, height: Int,
  yRowStride: Int, uvRowStride: Int, uvPixelStride: Int, rotationDegrees: Int,
): Triple<Int, Int, ByteArray> {
  val rotated = rotationDegrees == 90 || rotationDegrees == 270
  val rw = if (rotated) height else width
  val rh = if (rotated) width else height
  val out = ByteArray(rw * rh * 3 / 2)
  fun src(rx: Int, ry: Int, w: Int, h: Int): Pair<Int, Int> = when (rotationDegrees) {
    90 -> ry to (h - 1 - rx)
    180 -> (w - 1 - rx) to (h - 1 - ry)
    270 -> (w - 1 - ry) to rx
    else -> rx to ry
  }
  var o = 0
  for (ry in 0 until rh) for (rx in 0 until rw) {
    val (sx, sy) = src(rx, ry, width, height)
    out[o++] = y.get(sy * yRowStride + sx)
  }
  val cw = width / 2
  val ch = height / 2
  for (ry in 0 until rh / 2) for (rx in 0 until rw / 2) {
    val (sx, sy) = src(rx, ry, cw, ch)
    val i = sy * uvRowStride + sx * uvPixelStride
    out[o++] = v.get(i)
    out[o++] = u.get(i)
  }
  return Triple(rw, rh, out)
}
