package com.jarvis.app.ui

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.jarvis.app.JarvisApp
import com.jarvis.app.accessibility.JarvisAccessibilityService
import kotlinx.coroutines.delay

/** One required permission, with how to check it live and how to grant it. */
enum class Requirement(val title: String) {
    ACCESSIBILITY("Turn on the Jarvis Accessibility Service so it can see and use the screen"),
    MICROPHONE("Allow the microphone for voice sessions"),
    OVERLAY("Allow display over other apps for the floating bubble"),
    NOTIFICATIONS("Allow notifications"),
    SCREEN_CAPTURE("Allow screen capture without asking each session"),
    PHONE("Allow phone calls"),
    SMS("Allow sending SMS"),
    CONTACTS("Allow contacts"),
    CALENDAR("Allow calendar");

    val runtimePermissions: Array<String>
        get() = when (this) {
            MICROPHONE -> arrayOf(Manifest.permission.RECORD_AUDIO)
            NOTIFICATIONS -> arrayOf(Manifest.permission.POST_NOTIFICATIONS)
            PHONE -> arrayOf(Manifest.permission.CALL_PHONE)
            SMS -> arrayOf(Manifest.permission.SEND_SMS)
            CONTACTS -> arrayOf(Manifest.permission.READ_CONTACTS)
            CALENDAR -> arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            else -> emptyArray()
        }
}

object PermissionState {

    fun accessibilityEnabled(context: Context): Boolean {
        if (JarvisAccessibilityService.instance != null) return true
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    fun screenCaptureAllowed(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow("android:project_media", android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun granted(context: Context, r: Requirement): Boolean = when (r) {
        Requirement.ACCESSIBILITY -> accessibilityEnabled(context)
        Requirement.OVERLAY -> Settings.canDrawOverlays(context)
        Requirement.SCREEN_CAPTURE -> screenCaptureAllowed(context)
        else -> r.runtimePermissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    fun missing(context: Context): List<Requirement> = Requirement.entries.filterNot { granted(context, it) }

    fun settingsIntent(context: Context, r: Requirement): Intent? = when (r) {
        Requirement.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        Requirement.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        else -> null
    }
}

/**
 * Live permission state (spec 11.2.4): re-read on every resume, on accessibility-setting changes,
 * on service connect/disconnect, and every 750 ms while visible, so a banner disappears the moment
 * the permission is actually granted.
 */
@Composable
fun rememberMissingRequirements(): State<List<Requirement>> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(PermissionState.missing(context)) }
    val tick by JarvisApp.permissionTick.collectAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(tick) { state.value = PermissionState.missing(context) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) state.value = PermissionState.missing(context) }
        owner.lifecycle.addObserver(obs)
        val co = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { state.value = PermissionState.missing(context) }
        }
        context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, co)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            context.contentResolver.unregisterContentObserver(co)
        }
    }
    LaunchedEffect(owner) {
        while (true) {
            delay(750)
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                val now = PermissionState.missing(context)
                if (now != state.value) state.value = now
            }
        }
    }
    return state
}
