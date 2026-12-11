package com.jarvis.core.observe

/**
 * Detects an error or crash dialog on screen so the loop can refuse to report success next to it
 * (spec 6.1.3). Looks for dialog-class containers and the system crash / not-responding dialogs and
 * error wording in dialog nodes.
 */
object ErrorDialogDetector {
    private val ERROR_PHRASES = listOf(
        "has stopped", "keeps stopping", "isn't responding", "is not responding", "unfortunately",
        "error", "failed", "failure", "something went wrong", "try again", "couldn't", "could not",
        "unable to", "not sent", "no internet", "connection problem",
        "خطا", "متوقف شد", "پاسخ نمی‌دهد", "پاسخ نمیدهد", "ناموفق", "مشکلی پیش آمد", "دوباره تلاش کنید", "ارسال نشد",
    )
    private val DIALOG_CLASS_HINTS = listOf("AlertDialog", "Dialog", "DialogTitle", "alertTitle")
    private val SYSTEM_CRASH_IDS = listOf("android:id/aerr_", "android:id/alertTitle", "android:id/message")

    fun detect(packageName: String, nodes: List<UiNode>): Boolean {
        val dialogNodeIds = nodes.filter { n ->
            DIALOG_CLASS_HINTS.any { h -> n.cls?.contains(h, ignoreCase = true) == true || n.viewId?.contains(h, ignoreCase = true) == true }
        }.map { it.id }.toSet()
        val systemCrash = nodes.any { n -> n.viewId?.let { v -> v.startsWith("android:id/aerr_") } == true }
        if (systemCrash) return true
        val inDialog: (UiNode) -> Boolean = { n -> isDescendantOfAny(n, dialogNodeIds, nodes) || (packageName == "android" && SYSTEM_CRASH_IDS.any { n.viewId?.startsWith(it) == true }) }
        return nodes.any { n ->
            val t = listOfNotNull(n.text, n.desc).joinToString(" ").lowercase()
            t.isNotBlank() && inDialog(n) && ERROR_PHRASES.any { t.contains(it) }
        }
    }

    private fun isDescendantOfAny(n: UiNode, ids: Set<Int>, nodes: List<UiNode>): Boolean {
        if (ids.isEmpty()) return false
        val byId = nodes.associateBy { it.id }
        var cur: UiNode? = n
        var guard = 0
        while (cur != null && guard++ < 64) {
            if (cur.id in ids) return true
            cur = if (cur.parent >= 0) byId[cur.parent] else null
        }
        return false
    }
}
