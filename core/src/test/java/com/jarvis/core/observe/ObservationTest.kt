package com.jarvis.core.observe

import com.jarvis.core.fakes.FakeObserver.Companion.node
import com.jarvis.core.fakes.FakeObserver.Companion.obs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservationTest {

    @Test fun normalizedObservationIsAtMost24KB() {
        val nodes = (0 until 3000).map { node(it, text = "Item number $it with a fairly long label to inflate the payload", c = true, b = listOf(0, it, 1080, it + 40)) }
        val json = ObservationNormalizer.normalize(obs(nodes = nodes))
        val size = json.toByteArray(Charsets.UTF_8).size
        println("OBSERVATION_BYTES=$size")
        assertTrue("was $size", size <= 24 * 1024)
        assertTrue(json.contains("\"truncated\":true"))
    }

    @Test fun smallObservationIsNotTruncatedAndCarriesFlags() {
        val json = ObservationNormalizer.normalize(obs(secure = true))
        assertTrue(json.contains("\"truncated\":false"))
        assertTrue(json.contains("\"secure\":true"))
        assertTrue(json.contains("\"package\":\"com.example\""))
    }

    @Test fun detectsSystemCrashAndErrorDialogs() {
        assertTrue(ErrorDialogDetector.detect("android", listOf(node(0, text = "Chrome keeps stopping", viewId = "android:id/alertTitle"))))
        assertTrue(ErrorDialogDetector.detect("android", listOf(node(0, text = "Close app", viewId = "android:id/aerr_close"))))
        val dialog = listOf(
            node(0, cls = "android.app.AlertDialog", b = listOf(100, 800, 980, 1400)),
            node(1, text = "Message not sent. Try again.", parent = 0),
        )
        assertTrue(ErrorDialogDetector.detect("com.samsung.android.messaging", dialog))
        assertFalse(ErrorDialogDetector.detect("com.example", listOf(node(0, text = "Error codes explained"))))
    }

    @Test fun deltaReportsWhatChanged() {
        val a = obs(nodes = listOf(node(0, text = "Inbox")))
        val b = obs(pkg = "com.other", nodes = listOf(node(0, text = "Compose")))
        val d = ObservationDelta.between(a, b)
        assertTrue(d.packageChanged)
        assertEquals(listOf("Compose"), d.newTexts)
        assertEquals(listOf("Inbox"), d.goneTexts)
        assertTrue(d.screenChanged)
    }
}
