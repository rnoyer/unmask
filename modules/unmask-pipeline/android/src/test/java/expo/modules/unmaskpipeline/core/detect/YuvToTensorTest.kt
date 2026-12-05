package expo.modules.unmaskpipeline.core.detect

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YuvToTensorTest {
  private val pad = 114f / 255f

  /** Y plane [height] rows of [width] bytes, each row padded to [rowStride] with 255. */
  private fun yPlane(width: Int, height: Int, rowStride: Int, value: (x: Int, y: Int) -> Int): ByteBuffer {
    val b = ByteArray(rowStride * height) { 255.toByte() }
    for (y in 0 until height) for (x in 0 until width) b[y * rowStride + x] = value(x, y).toByte()
    return ByteBuffer.wrap(b)
  }

  private fun uvPlane(width: Int, height: Int, value: Int) = ByteBuffer.wrap(ByteArray(width / 2 * height / 2) { value.toByte() })

  private fun convert(
    y: ByteBuffer, width: Int, height: Int, yRowStride: Int, rotation: Int, inputSize: Int, uv: Int = 128,
  ): FloatArray {
    val out = FloatArray(3 * inputSize * inputSize)
    yuv420ToChw(y, uvPlane(width, height, uv), uvPlane(width, height, uv), width, height, yRowStride, width / 2, 1, rotation, inputSize, out)
    return out
  }

  @Test
  fun yuvStridePaddingIgnored() {
    val values = { x: Int, y: Int -> 40 + 30 * x + 10 * y }
    val packed = convert(yPlane(4, 2, 4, values), 4, 2, 4, 0, 4)
    val padded = convert(yPlane(4, 2, 8, values), 4, 2, 8, 0, 4)
    assertArrayEquals(packed, padded, 0f)
  }

  @Test
  fun yuvGreyIsGrey() {
    val out = convert(yPlane(8, 6, 8) { _, _ -> 128 }, 8, 6, 8, 0, 16)
    val content = out.filter { it != pad }
    assertTrue(content.isNotEmpty())
    assertTrue(content.all { kotlin.math.abs(it - 128f / 255f) <= 1f / 255f })
  }

  @Test
  fun rotation90SwapsDims() {
    // Source 4×2 landscape; rotated 90° it is 2×4 portrait. At input 4: scale 1, padX 1, padY 0.
    val values = { x: Int, y: Int -> 50 + 10 * y + x }
    val out = convert(yPlane(4, 2, 4, values), 4, 2, 4, 90, 4)
    val size = 4
    fun r(ox: Int, oy: Int) = out[oy * size + ox] // R plane; U = V = 128 so R = Y / 255
    for (oy in 0 until 4) {
      assertEquals(pad, r(0, oy), 0f)
      assertEquals(pad, r(3, oy), 0f)
      // Rotated (rx, ry) = source (x = ry, y = H − 1 − rx) for a clockwise rotation.
      assertEquals((50 + 10 * 1 + oy) / 255f, r(1, oy), 1e-6f)
      assertEquals((50 + 10 * 0 + oy) / 255f, r(2, oy), 1e-6f)
    }
  }

  @Test
  fun planesAreRgbOrder() {
    // Strong red: V high → R > B; planar CHW, R first.
    val out = FloatArray(3 * 4 * 4)
    yuv420ToChw(
      yPlane(4, 4, 4) { _, _ -> 128 }, uvPlane(4, 4, 128), uvPlane(4, 4, 255),
      4, 4, 4, 2, 1, 0, 4, out,
    )
    val plane = 16
    assertTrue(out[0] > out[2 * plane])
  }
}
