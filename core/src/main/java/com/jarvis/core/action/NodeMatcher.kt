package com.jarvis.core.action

import com.jarvis.core.observe.UiNode
import java.text.Normalizer

/**
 * Element lookup for tap_text / long_press_text / type_text (spec 9.4.4): matches on text,
 * content description and hint, and taps the smallest clickable ancestor of the match.
 */
object NodeMatcher {

    fun normalize(s: String?): String {
        if (s == null) return ""
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC)
            .replace('\u064A', '\u06CC') // Arabic yeh -> Persian yeh
            .replace('\u0643', '\u06A9') // Arabic kaf -> Persian kaf
            .replace("\u200C", " ")      // zero-width non-joiner
            .replace("\u200F", "").replace("\u200E", "")
        return n.lowercase().trim().replace(Regex("\\s+"), " ")
    }

    private fun fields(n: UiNode): List<String> = listOf(n.text, n.desc, n.hint).map(::normalize).filter { it.isNotEmpty() }

    fun isExact(n: UiNode, query: String): Boolean = normalize(query).let { q -> fields(n).any { it == q } }

    fun matches(n: UiNode, query: String, exact: Boolean): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return false
        return fields(n).any { if (exact) it == q else it == q || it.contains(q) }
    }

    /** Matches ordered best first: exact before partial, then smallest area, then top-to-bottom. */
    fun find(nodes: List<UiNode>, query: String, exact: Boolean = false, editableOnly: Boolean = false): List<UiNode> =
        nodes.filter { matches(it, query, exact) && (!editableOnly || it.e) && it.width > 0 && it.height > 0 }
            .sortedWith(compareBy<UiNode>({ if (isExact(it, query)) 0 else 1 }, { it.area }, { it.top }, { it.left }))

    /** The smallest clickable node among the match itself and its ancestors; null if none is clickable. */
    fun smallestClickableAncestor(nodes: List<UiNode>, match: UiNode, long: Boolean = false): UiNode? {
        val byId = nodes.associateBy { it.id }
        val chain = generateSequence(match) { cur -> if (cur.parent >= 0) byId[cur.parent] else null }.take(64).toList()
        return chain.filter { if (long) it.lc || it.c else it.c }.minByOrNull { it.area }
    }

    /** Resolves the node to act on for a text query; falls back to the match itself (tapped by coordinates). */
    fun resolve(nodes: List<UiNode>, query: String, index: Int = 0, exact: Boolean = false, long: Boolean = false): UiNode? {
        val found = find(nodes, query, exact)
        val m = found.getOrNull(index) ?: return null
        return smallestClickableAncestor(nodes, m, long) ?: m
    }
}
