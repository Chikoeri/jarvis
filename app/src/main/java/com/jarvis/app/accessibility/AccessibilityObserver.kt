package com.jarvis.app.accessibility

import com.jarvis.core.loop.ScreenObserver
import com.jarvis.core.observe.ErrorDialogDetector
import com.jarvis.core.observe.Observation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/**
 * Full observation (spec 9.1.3): package, activity, flattened multi-window node list, focused field,
 * window flags (FLAG_SECURE) and a JPEG screenshot (<= 540 px, quality 50). The interface tree and
 * the screen capture run in parallel.
 */
class AccessibilityObserver(private val capture: () -> ScreenCapture?) : ScreenObserver {

    override suspend fun observe(): Observation = coroutineScope {
        // Let the UI settle briefly after an action before reading it.
        delay(SETTLE_MS)
        val frameJob = async(Dispatchers.Default) { capture()?.capture() }
        val service = JarvisAccessibilityService.instance
            ?: throw IllegalStateException("the Jarvis Accessibility Service is not enabled")
        val snap = service.nodes() ?: throw IllegalStateException("no window content is available")
        val frame = frameJob.await()
        val flagSecure = service.foregroundSecure(snap.packageName) == true
        Observation(
            packageName = snap.packageName,
            activity = snap.activity,
            nodes = snap.nodes,
            secure = flagSecure,
            screenshotJpeg = if (flagSecure || frame?.black == true) null else frame?.jpeg,
            screenshotBlack = frame?.black == true,
            errorDialog = ErrorDialogDetector.detect(snap.packageName, snap.nodes),
            focusedNodeId = snap.focusedId,
            toast = snap.toast,
            screenWidth = snap.width,
            screenHeight = snap.height,
        )
    }

    companion object {
        const val SETTLE_MS = 60L
    }
}
