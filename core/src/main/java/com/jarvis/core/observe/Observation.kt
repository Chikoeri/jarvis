package com.jarvis.core.observe

import kotlinx.serialization.Serializable

/**
 * One interface node from the live accessibility tree, flattened.
 * b = bounds [left, top, right, bottom] in screen pixels.
 */
@Serializable
data class UiNode(
    val id: Int,
    val parent: Int = -1,
    val text: String? = null,
    val desc: String? = null,
    val hint: String? = null,
    val cls: String? = null,
    val viewId: String? = null,
    val b: List<Int> = listOf(0, 0, 0, 0),
    val c: Boolean = false,
    val lc: Boolean = false,
    val e: Boolean = false,
    val s: Boolean = false,
    val f: Boolean = false,
    val w: Int = 0,
) {
    val left: Int get() = b.getOrElse(0) { 0 }
    val top: Int get() = b.getOrElse(1) { 0 }
    val right: Int get() = b.getOrElse(2) { 0 }
    val bottom: Int get() = b.getOrElse(3) { 0 }
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/**
 * A snapshot of the phone screen: interface tree, window flags and screenshot (spec glossary, 9.1.3).
 */
data class Observation(
    val packageName: String,
    val activity: String?,
    val nodes: List<UiNode>,
    /** True when the foreground window carries FLAG_SECURE. */
    val secure: Boolean,
    /** JPEG, at most 540 px on the long edge, quality 50. Null when unavailable or withheld. */
    val screenshotJpeg: ByteArray?,
    /** True when the captured frame was all black. */
    val screenshotBlack: Boolean,
    val errorDialog: Boolean,
    val focusedNodeId: Int?,
    val toast: String? = null,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    val focusedNode: UiNode? get() = focusedNodeId?.let { id -> nodes.firstOrNull { it.id == id } }

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)

    companion object {
        val EMPTY = Observation("", null, emptyList(), false, null, false, false, null)
    }
}
