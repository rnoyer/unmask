package expo.modules.unmaskpipeline.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HardwareLevelTest {
  // Values of CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_* (stable Android API constants).
  @Test
  fun mapsEveryKnownLevel() {
    assertEquals("LIMITED", hardwareLevelName(0))
    assertEquals("FULL", hardwareLevelName(1))
    assertEquals("LEGACY", hardwareLevelName(2))
    assertEquals("LEVEL_3", hardwareLevelName(3))
    assertEquals("EXTERNAL", hardwareLevelName(4))
  }

  @Test
  fun unknownOrMissingIsUnknown() {
    assertEquals("UNKNOWN", hardwareLevelName(null))
    assertEquals("UNKNOWN", hardwareLevelName(99))
  }
}
