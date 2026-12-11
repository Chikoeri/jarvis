package com.jarvis.app.ui

import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.jarvis.app.JarvisApp
import com.jarvis.app.service.SessionBus
import com.jarvis.app.service.SessionService
import com.jarvis.core.root.RootShell
import kotlinx.coroutines.launch

/**
 * Starts an on-demand session from a visible activity (main screen or assistant sheet): microphone
 * permission, then the MediaProjection grant (pre-approved through root appops when root is
 * available), then the session service.
 */
class SessionStarter(private val activity: ComponentActivity, private val onBlocked: (String) -> Unit) {

    private val micLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) requestProjection() else onBlocked("Microphone permission is needed for a voice session.")
        }

    private val projectionLauncher: ActivityResultLauncher<android.content.Intent> =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            // Without the grant the session still runs, working from interface text only.
            SessionService.start(activity, r.resultCode, if (r.resultCode == Activity.RESULT_OK) r.data else null)
        }

    fun toggle() {
        if (SessionBus.active.value) {
            SessionService.end(activity)
            return
        }
        start()
    }

    fun start() {
        if (SessionBus.active.value) return
        if (activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        requestProjection()
    }

    private fun requestProjection() {
        activity.lifecycleScope.launch {
            if (!PermissionState.screenCaptureAllowed(activity)) grantProjectionAppOp()
            val mpm = activity.getSystemService(MediaProjectionManager::class.java)
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    companion object {
        /** Root: allow PROJECT_MEDIA so the capture consent is granted without a dialog every session. */
        suspend fun grantProjectionAppOp(): Boolean {
            val app = JarvisApp.instance
            val r = app.root.run("appops set ${RootShell.q(app.packageName)} PROJECT_MEDIA allow")
            JarvisApp.permissionsChanged()
            return r.ok
        }
    }
}
