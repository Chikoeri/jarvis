package com.jarvis.app.accessibility

import com.jarvis.core.root.RootShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * FLAG_SECURE detection through the window flags (spec 6.3.2). The Accessibility Service reports
 * every foreground-window change; on each change this probe reads the focused window's layout
 * flags (`dumpsys window`, through root) and caches whether WindowManager.LayoutParams.FLAG_SECURE
 * is set, so the per-step observation pays nothing for it. The loop also checks for an all-black
 * capture, which catches a protected window before the probe has refreshed.
 */
class SecureWindowProbe(private val root: RootShell) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var key: String? = null
    @Volatile private var secure: Boolean = false
    private var job: Job? = null

    /** Last known FLAG_SECURE state of the window identified by [windowKey]; null when not probed yet. */
    fun cached(windowKey: String): Boolean? = if (key == windowKey) secure else null

    fun onWindowChanged(windowKey: String) {
        if (windowKey == key) return
        job?.cancel()
        job = scope.launch {
            val r = root.run("dumpsys window windows", 3_000)
            if (!r.ok) return@launch
            secure = parseFocusedSecure(r.stdout)
            key = windowKey
        }
    }

    companion object {
        private val focusRegex = Regex("mCurrentFocus=Window\\{[0-9a-f]+ u\\d+ ([^}]+)\\}")
        private val headerRegex = Regex("^\\s*Window #\\d+ Window\\{[0-9a-f]+ u\\d+ ([^}]+)\\}")

        /** True when the focused window's `fl=` flags contain SECURE. */
        fun parseFocusedSecure(dump: String): Boolean {
            val focused = focusRegex.find(dump)?.groupValues?.get(1)?.trim() ?: return false
            var current: String? = null
            for (line in dump.lineSequence()) {
                val header = headerRegex.find(line)
                if (header != null) {
                    current = header.groupValues[1].trim()
                    continue
                }
                if (current == focused) {
                    val idx = line.indexOf("fl=")
                    if (idx >= 0) {
                        val flags = line.substring(idx + 3).trim().split(Regex("\\s+"))
                        if ("SECURE" in flags) return true
                    }
                }
            }
            return false
        }
    }
}
