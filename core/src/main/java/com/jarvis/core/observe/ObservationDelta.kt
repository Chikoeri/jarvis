package com.jarvis.core.observe

import kotlinx.serialization.Serializable

/** What changed on screen between two observations (spec 9.4.6: every action returns a delta). */
@Serializable
data class ObservationDelta(
    val packageChanged: Boolean,
    val fromPackage: String,
    val toPackage: String,
    val nodesAdded: Int,
    val nodesRemoved: Int,
    val newTexts: List<String>,
    val goneTexts: List<String>,
    val focusChanged: Boolean,
    val errorDialog: Boolean,
    val screenChanged: Boolean,
) {
    companion object {
        private fun label(n: UiNode): String? = (n.text?.takeIf { it.isNotBlank() } ?: n.desc?.takeIf { it.isNotBlank() })?.take(80)

        fun between(before: Observation, after: Observation): ObservationDelta {
            val b = before.nodes.mapNotNull(::label).toSet()
            val a = after.nodes.mapNotNull(::label).toSet()
            val added = a - b
            val gone = b - a
            val pkgChanged = before.packageName != after.packageName
            val focusChanged = before.focusedNode?.let { label(it) to it.b } != after.focusedNode?.let { label(it) to it.b }
            return ObservationDelta(
                packageChanged = pkgChanged,
                fromPackage = before.packageName,
                toPackage = after.packageName,
                nodesAdded = (after.nodes.size - before.nodes.size).coerceAtLeast(0),
                nodesRemoved = (before.nodes.size - after.nodes.size).coerceAtLeast(0),
                newTexts = added.take(10),
                goneTexts = gone.take(10),
                focusChanged = focusChanged,
                errorDialog = after.errorDialog,
                screenChanged = pkgChanged || added.isNotEmpty() || gone.isNotEmpty() || focusChanged ||
                    before.nodes.map { it.b } != after.nodes.map { it.b },
            )
        }
    }
}
