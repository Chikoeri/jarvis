package com.jarvis.app

import com.jarvis.app.accessibility.ScreenCapture
import com.jarvis.app.accessibility.SecureWindowProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureAndSecureTest {

    @Test fun screenshotIsAtMost540OnTheLongEdgeAtQuality50() {
        assertEquals(540, ScreenCapture.MAX_LONG_EDGE)
        assertEquals(50, ScreenCapture.JPEG_QUALITY)
        val (w, h) = ScreenCapture.scaledSize(1080, 2340) // Galaxy A15 panel
        assertEquals(540, maxOf(w, h))
        assertEquals(249, w)
        val (lw, lh) = ScreenCapture.scaledSize(2340, 1080)
        assertEquals(540, lw)
        assertEquals(249, lh)
    }

    @Test fun allBlackFrameIsDetected() {
        assertTrue(ScreenCapture.isAllBlack(IntArray(64) { 0xFF000000.toInt() }))
        assertTrue(ScreenCapture.isAllBlack(IntArray(64) { 0xFF050505.toInt() }))
        assertFalse(ScreenCapture.isAllBlack(IntArray(64) { if (it == 10) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }))
    }

    private val dump = """
WINDOW MANAGER WINDOWS (dumpsys window windows)
  Window #5 Window{a1b2c3 u0 com.samsung.android.app.notes/com.samsung.android.app.notes.MainActivity}:
    mDisplayId=0 rootTaskId=12 mSession=Session{1 2:u0a10}
    mAttrs={(0,0)(fillxfill) sim={adjust=resize} ty=BASE_APPLICATION fmt=TRANSPARENT
      fl=LAYOUT_IN_SCREEN LAYOUT_INSET_DECOR SPLIT_TOUCH HARDWARE_ACCELERATED DRAWS_SYSTEM_BAR_BACKGROUNDS
  Window #4 Window{d4e5f6 u0 com.bank.app/com.bank.app.LoginActivity}:
    mDisplayId=0 rootTaskId=13
    mAttrs={(0,0)(fillxfill) sim={adjust=pan} ty=BASE_APPLICATION fmt=TRANSPARENT
      fl=LAYOUT_IN_SCREEN SECURE LAYOUT_INSET_DECOR SPLIT_TOUCH HARDWARE_ACCELERATED
  mCurrentFocus=Window{d4e5f6 u0 com.bank.app/com.bank.app.LoginActivity}
""".trimIndent()

    @Test fun focusedSecureWindowIsDetectedFromItsFlags() {
        assertTrue(SecureWindowProbe.parseFocusedSecure(dump))
        val notesFocused = dump.replace("mCurrentFocus=Window{d4e5f6 u0 com.bank.app/com.bank.app.LoginActivity}", "mCurrentFocus=Window{a1b2c3 u0 com.samsung.android.app.notes/com.samsung.android.app.notes.MainActivity}")
        assertFalse(SecureWindowProbe.parseFocusedSecure(notesFocused))
        assertFalse(SecureWindowProbe.parseFocusedSecure(""))
    }
}
