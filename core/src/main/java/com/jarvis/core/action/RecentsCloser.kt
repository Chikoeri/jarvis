package com.jarvis.core.action

import com.jarvis.core.observe.UiNode

/** One UI recents screen: the "Close all" control and the empty-state check (spec 9.4.2). */
object RecentsCloser {
    /** Labels of One UI's close-all control, English and Persian. */
    val CLOSE_ALL_LABELS = listOf("Close all", "بستن همه", "پاک کردن همه", "Clear all")

    /** One UI's empty recents text. */
    val EMPTY_LABELS = listOf("No recent items", "No recently used apps", "هیچ مورد اخیری وجود ندارد", "موردی وجود ندارد", "هیچ برنامه اخیری وجود ندارد")

    fun findCloseAll(nodes: List<UiNode>): UiNode? {
        for (label in CLOSE_ALL_LABELS) {
            val m = NodeMatcher.find(nodes, label, exact = true).firstOrNull() ?: continue
            return NodeMatcher.smallestClickableAncestor(nodes, m) ?: m
        }
        return null
    }

    /** Recents is empty when an empty-state label is visible, or the close-all control is gone. */
    fun isEmpty(nodes: List<UiNode>): Boolean =
        EMPTY_LABELS.any { l -> NodeMatcher.find(nodes, l).isNotEmpty() } || findCloseAll(nodes) == null
}
