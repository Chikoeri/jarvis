package com.jarvis.core.action

import com.jarvis.core.observe.UiNode
import kotlin.math.roundToInt

/** Scroll gestures computed from the scrollable container's bounds (spec 9.4.5), never a fixed pixel value. */
object ScrollMath {
    data class Gesture(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Long)

    /** The container to scroll: the scrollable ancestor of [targetText]'s match, else the largest scrollable node. */
    fun container(nodes: List<UiNode>, targetText: String?): UiNode? {
        val byId = nodes.associateBy { it.id }
        if (!targetText.isNullOrBlank()) {
            NodeMatcher.find(nodes, targetText).firstOrNull()?.let { m ->
                generateSequence(m) { c -> if (c.parent >= 0) byId[c.parent] else null }.take(64).firstOrNull { it.s }?.let { return it }
            }
        }
        return nodes.filter { it.s && it.area > 0 }.maxByOrNull { it.area }
    }

    /**
     * @param direction where the content moves into view: "down" reveals content below (finger moves up)
     * @param amount fraction of the container's extent, 0.1..1.0
     */
    fun gesture(left: Int, top: Int, right: Int, bottom: Int, direction: String, amount: Double = 0.6): Gesture {
        val a = amount.coerceIn(0.1, 1.0)
        val w = (right - left).coerceAtLeast(1)
        val h = (bottom - top).coerceAtLeast(1)
        val cx = left + w / 2
        val cy = top + h / 2
        // keep a 10% inset so the gesture starts and ends inside the container
        val usableH = h * 0.8
        val usableW = w * 0.8
        val dy = (usableH * a).roundToInt()
        val dx = (usableW * a).roundToInt()
        val g = when (direction) {
            "down" -> Gesture(cx, cy + dy / 2, cx, cy - dy / 2, 0)
            "up" -> Gesture(cx, cy - dy / 2, cx, cy + dy / 2, 0)
            "right" -> Gesture(cx + dx / 2, cy, cx - dx / 2, cy, 0)
            "left" -> Gesture(cx - dx / 2, cy, cx + dx / 2, cy, 0)
            else -> throw IllegalArgumentException("direction $direction")
        }
        val distance = maxOf(kotlin.math.abs(g.x2 - g.x1), kotlin.math.abs(g.y2 - g.y1))
        return g.copy(durationMs = (200L + distance / 3L).coerceIn(250L, 900L))
    }
}
