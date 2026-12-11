package com.jarvis.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.jarvis.app.JarvisApp
import com.jarvis.core.action.GlobalAction
import com.jarvis.core.action.ScreenHands
import com.jarvis.core.action.ScreenNodes
import com.jarvis.core.observe.UiNode
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The hands (spec 9.1): parses the full live interface tree across all windows (apps, dialogs,
 * sheets, system UI, input method) and acts through node actions and dispatchGesture.
 */
class JarvisAccessibilityService : AccessibilityService(), ScreenHands {

    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
            private set
        private const val MAX_NODES = 1500
        private const val TOAST_TTL_MS = 3_500L
    }

    @Volatile private var lastNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()
    @Volatile private var lastActivity: String? = null
    @Volatile private var lastToast: String? = null
    @Volatile private var lastToastAt = 0L
    private val probe by lazy { SecureWindowProbe((application as JarvisApp).root) }

    override fun onServiceConnected() {
        instance = this
        JarvisApp.permissionsChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        JarvisApp.permissionsChanged()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val cls = event.className?.toString()
                if (cls != null && !cls.startsWith("android.widget.") && !cls.startsWith("android.view.")) lastActivity = cls
                val pkg = event.packageName?.toString().orEmpty()
                probe.onWindowChanged("$pkg/${lastActivity.orEmpty()}")
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                if (event.className?.toString()?.contains("Toast") == true) {
                    lastToast = event.text.joinToString(" ")
                    lastToastAt = System.currentTimeMillis()
                }
            }
        }
    }

    /** Cached FLAG_SECURE state of the current foreground window (null when not yet probed). */
    fun foregroundSecure(packageName: String): Boolean? = probe.cached("$packageName/${lastActivity.orEmpty()}")

    // ------------------------------------------------------------------ tree

    override fun nodes(): ScreenNodes? {
        val wins: List<AccessibilityWindowInfo> = try { windows } catch (e: Exception) { emptyList() }
        val roots = if (wins.isNotEmpty()) {
            wins.sortedByDescending { it.layer }.mapNotNull { w -> w.root?.let { it to w } }
        } else {
            listOfNotNull(rootInActiveWindow?.let { it to null })
        }
        if (roots.isEmpty()) return null
        val out = ArrayList<UiNode>(256)
        val map = HashMap<Int, AccessibilityNodeInfo>(256)
        var focused: Int? = null
        val rect = Rect()
        roots.forEachIndexed { windowIndex, (root, _) ->
            val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            stack.addLast(root to -1)
            while (stack.isNotEmpty() && out.size < MAX_NODES) {
                val (n, parent) = stack.removeLast()
                if (!n.isVisibleToUser && parent >= 0) continue
                val id = out.size
                n.getBoundsInScreen(rect)
                out += UiNode(
                    id = id,
                    parent = parent,
                    text = n.text?.toString(),
                    desc = n.contentDescription?.toString(),
                    hint = n.hintText?.toString(),
                    cls = n.className?.toString(),
                    viewId = n.viewIdResourceName,
                    b = listOf(rect.left, rect.top, rect.right, rect.bottom),
                    c = n.isClickable,
                    lc = n.isLongClickable,
                    e = n.isEditable,
                    s = n.isScrollable,
                    f = n.isFocused,
                    w = windowIndex,
                )
                map[id] = n
                if (n.isFocused && n.isEditable && focused == null) focused = id
                for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.addLast(it to id) }
            }
        }
        if (focused == null) {
            findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { f ->
                f.getBoundsInScreen(rect)
                focused = out.firstOrNull { it.e && it.b == listOf(rect.left, rect.top, rect.right, rect.bottom) }?.id
            }
        }
        lastNodes = map
        val active = rootInActiveWindow
        val pkg = active?.packageName?.toString() ?: roots.first().first.packageName?.toString().orEmpty()
        val dm = resources.displayMetrics
        val toast = lastToast?.takeIf { System.currentTimeMillis() - lastToastAt < TOAST_TTL_MS }
        return ScreenNodes(pkg, lastActivity, out, focused, dm.widthPixels, dm.heightPixels, toast)
    }

    private fun node(id: Int): AccessibilityNodeInfo? = lastNodes[id]

    override fun click(nodeId: Int): Boolean = node(nodeId)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    override fun longClick(nodeId: Int): Boolean = node(nodeId)?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true
    override fun focus(nodeId: Int): Boolean {
        val n = node(nodeId) ?: return false
        return n.performAction(AccessibilityNodeInfo.ACTION_FOCUS) || n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override fun setText(nodeId: Int, text: String): Boolean {
        val n = node(nodeId) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override fun imeEnter(nodeId: Int): Boolean =
        node(nodeId)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true

    // ------------------------------------------------------------------ gestures

    private suspend fun dispatch(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1)))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    override suspend fun tap(x: Int, y: Int): Boolean =
        dispatch(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 60)

    override suspend fun longPress(x: Int, y: Int, durationMs: Long): Boolean =
        dispatch(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, durationMs)

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean =
        dispatch(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, durationMs)

    override fun global(action: GlobalAction): Boolean = performGlobalAction(
        when (action) {
            GlobalAction.BACK -> GLOBAL_ACTION_BACK
            GlobalAction.HOME -> GLOBAL_ACTION_HOME
            GlobalAction.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            GlobalAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
        }
    )

    override fun launch(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }
}
