package com.jarvis.core.action

/**
 * Resolves open_app's argument to a package (spec 9.4.1): by installed package name first, then by
 * launcher label among other apps. Jarvis's own package is never a candidate, so "Settings" resolves
 * to Android's own Settings (com.android.settings), never to Jarvis's settings screen.
 */
object AppResolver {
    const val SYSTEM_SETTINGS_PACKAGE = "com.android.settings"

    data class AppEntry(val label: String, val packageName: String)

    fun resolve(query: String, launchable: List<AppEntry>, installedPackages: Set<String>, ownPackage: String): String? {
        val q = query.trim()
        if (q.isEmpty()) return null
        if (q != ownPackage && q in installedPackages) return q
        val candidates = launchable.filter { it.packageName != ownPackage }
        val nq = NodeMatcher.normalize(q)
        val exact = candidates.filter { NodeMatcher.normalize(it.label) == nq }
        pick(exact)?.let { return it }
        val prefix = candidates.filter { NodeMatcher.normalize(it.label).startsWith(nq) }
        pick(prefix)?.let { return it }
        val contains = candidates.filter { NodeMatcher.normalize(it.label).contains(nq) }
        pick(contains)?.let { return it }
        return candidates.firstOrNull { it.packageName.lowercase().endsWith("." + nq.replace(" ", "")) }?.packageName
    }

    /** Several apps share a label: the platform Settings package wins, otherwise the first by label. */
    private fun pick(list: List<AppEntry>): String? {
        if (list.isEmpty()) return null
        list.firstOrNull { it.packageName == SYSTEM_SETTINGS_PACKAGE }?.let { return it.packageName }
        return list.sortedBy { it.label.length }.first().packageName
    }
}
