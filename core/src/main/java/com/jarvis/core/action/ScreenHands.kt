package com.jarvis.core.action

import android.content.Intent
import com.jarvis.core.observe.UiNode

/** Global system actions available to the accessibility layer. */
enum class GlobalAction { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

/** The live interface tree across all windows at one moment. */
data class ScreenNodes(
    val packageName: String,
    val activity: String?,
    val nodes: List<UiNode>,
    val focusedId: Int?,
    val width: Int,
    val height: Int,
    val toast: String? = null,
)

/**
 * The accessibility hands, implemented by the app's Accessibility Service: node actions where they
 * are more reliable (click, set text) and dispatchGesture for taps, long-presses and swipes.
 * Node ids refer to the most recent [nodes] snapshot.
 */
interface ScreenHands {
    fun nodes(): ScreenNodes?
    fun click(nodeId: Int): Boolean
    fun longClick(nodeId: Int): Boolean
    fun setText(nodeId: Int, text: String): Boolean
    fun focus(nodeId: Int): Boolean
    fun imeEnter(nodeId: Int): Boolean
    suspend fun tap(x: Int, y: Int): Boolean
    suspend fun longPress(x: Int, y: Int, durationMs: Long): Boolean
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean
    fun global(action: GlobalAction): Boolean
    /** Starts an activity from the accessibility service context (allowed from the background). */
    fun launch(intent: Intent): Boolean
}
