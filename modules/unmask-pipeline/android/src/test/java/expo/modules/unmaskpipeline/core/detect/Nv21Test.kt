package expo.modules.unmaskpipeline.core.detect

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Nv21Test {
  private fun b(vararg v: Int) = ByteBuffer.wrap(ByteArray(v.size) { v[it].toByte() })

  @Test
  fun stridesAreRemovedAndChromaInterleavedVu() {
    // 4×2, Y row stride 6 (2 padding bytes), U/V 2×1 with pixel stride 1.
    val y = b(1, 2, 3, 4, 99, 99, 5, 6, 7, 8, 99, 99)
    val (w, h, nv21) = yuv420ToNv21(y, b(10, 11), b(20, 21), 4, 2, 6, 2, 1, 0)
    assertEquals(4 to 2, w to h)
    assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), nv21)
  }

  @Test
  fun rotation90SwapsDims() {
    // Y 4×2: rows [1 2 3 4] [5 6 7 8]. Rotated clockwise: 2×4, rows [5 1] [6 2] [7 3] [8 4].
    val y = b(1, 2, 3, 4, 5, 6, 7, 8)
    val (w, h, nv21) = yuv420ToNv21(y, b(10, 11), b(20, 21), 4, 2, 4, 2, 1, 90)
    assertEquals(2 to 4, w to h)
    assertArrayEquals(byteArrayOf(5, 1, 6, 2, 7, 3, 8, 4), nv21.copyOfRange(0, 8))
    // Chroma 2×1 rotated → 1×2: (V,U) of column 0 then column 1.
    assertArrayEquals(byteArrayOf(20, 10, 21, 11), nv21.copyOfRange(8, 12))
  }
}
