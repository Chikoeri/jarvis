package com.jarvis.core.action

import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import com.jarvis.core.loop.ActionRunner
import com.jarvis.core.loop.ScreenObserver
import com.jarvis.core.loop.Speaker
import com.jarvis.core.observe.UiNode
import com.jarvis.core.root.RootShell
import com.jarvis.core.root.RootShell.Companion.q
import com.jarvis.core.voice.AudioCapture
import com.jarvis.core.voice.MicTap
import com.jarvis.core.voice.Pcm
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlin.coroutines.resume

/**
 * The single executor (spec 7.4, 9.3). Every action of the schema is dispatched by one exhaustive
 * `when` over [ActionType], so an action without an implementation does not compile.
 * Accessibility first; root (`su -c`) where accessibility cannot reach (spec 9.2).
 */
class ActionExecutor(
    private val context: Context,
    private val hands: () -> ScreenHands?,
    private val root: RootShell,
    private val speaker: Speaker,
    private val observer: ScreenObserver,
    private val mic: MicTap?,
) : ActionRunner {

    private val pm: PackageManager = context.packageManager
    private val ownPackage: String = context.packageName
    private val json = Json { encodeDefaults = true }

    override suspend fun execute(action: Action): ActionOutcome = try {
        dispatch(action)
    } catch (e: SecurityException) {
        ActionOutcome.fail("${action.name}: permission denied (${e.message})")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ActionOutcome.fail("${action.name}: ${e.javaClass.simpleName}: ${e.message}")
    }

    private suspend fun dispatch(a: Action): ActionOutcome = when (a.type) {
        // ------------------------------------------------------------ apps and navigation
        ActionType.OPEN_APP -> openApp(a.str("app")!!)
        ActionType.OPEN_URL -> openUrl(a.str("url")!!)
        ActionType.OPEN_PROFILE -> openProfile(a.str("platform")!!, a.str("username")!!)
        ActionType.LIST_APPS -> listApps()
        ActionType.BACK -> global(GlobalAction.BACK)
        ActionType.HOME -> global(GlobalAction.HOME)
        ActionType.RECENTS -> global(GlobalAction.RECENTS)
        ActionType.CLOSE_ALL_APPS -> closeAllApps()
        ActionType.OPEN_NOTIFICATIONS -> global(GlobalAction.NOTIFICATIONS)
        ActionType.OPEN_QUICK_SETTINGS -> global(GlobalAction.QUICK_SETTINGS)
        // ------------------------------------------------------------ screen
        ActionType.READ_SCREEN -> readScreen(false)
        ActionType.SCREENSHOT -> readScreen(true)
        ActionType.TAP_TEXT -> tapText(a.str("text")!!, a.int("index") ?: 0, a.bool("exact") ?: false, long = false, durationMs = 0)
        ActionType.TAP_XY -> gesture("tap_xy") { it.tap(a.int("x")!!, a.int("y")!!) }
        ActionType.LONG_PRESS_TEXT -> tapText(a.str("text")!!, a.int("index") ?: 0, false, long = true, durationMs = (a.int("duration_ms") ?: 800).toLong())
        ActionType.LONG_PRESS_XY -> gesture("long_press_xy") { it.longPress(a.int("x")!!, a.int("y")!!, (a.int("duration_ms") ?: 800).toLong()) }
        ActionType.SCROLL -> scroll(a.str("direction")!!, a.str("target_text"), a.double("amount") ?: 0.6)
        ActionType.SWIPE -> gesture("swipe") { it.swipe(a.int("x1")!!, a.int("y1")!!, a.int("x2")!!, a.int("y2")!!, (a.int("duration_ms") ?: 300).toLong()) }
        ActionType.TYPE_TEXT -> typeText(a.str("text")!!, a.str("field"), a.bool("append") ?: false)
        ActionType.PRESS_KEY -> pressKey(a.str("key")!!)
        ActionType.SUBMIT -> submit()
        ActionType.CLEAR_TEXT -> clearText(a.str("field"))
        ActionType.WAIT -> { delay(a.int("ms")!!.toLong()); ActionOutcome.ok() }
        // ------------------------------------------------------------ device
        ActionType.GET_DEVICE_STATE -> deviceState()
        ActionType.GET_BATTERY -> ActionOutcome.ok(battery())
        ActionType.SET_SETTING -> setSetting(a.str("namespace")!!, a.str("key")!!, a.str("value")!!)
        ActionType.SET_RINGTONE -> setRingtone(a.str("file_path")!!, a.str("type")!!)
        ActionType.TOGGLE -> toggle(a.str("target")!!, a.str("state") == "on")
        ActionType.SET_ALARM -> setAlarm(a.int("hour")!!, a.int("minute")!!, a.str("label"), a.intList("days"))
        ActionType.SET_TIMER -> setTimer(a.int("seconds")!!, a.str("label"))
        ActionType.ADD_CALENDAR_EVENT -> addCalendarEvent(a)
        ActionType.COPY_TO_CLIPBOARD -> copyToClipboard(a.str("text")!!)
        ActionType.SHARE_TEXT -> shareText(a.str("text")!!, a.str("package"))
        ActionType.OPEN_SETTINGS_PAGE -> openSettingsPage(a.str("page")!!, a.str("package"))
        // ------------------------------------------------------------ comms
        ActionType.CALL -> call(a.str("number"), a.str("contact"))
        ActionType.SEND_SMS -> sendSms(a.str("number"), a.str("contact"), a.str("message")!!)
        ActionType.SEND_WHATSAPP -> sendWhatsapp(a.str("phone")!!, a.str("message")!!)
        ActionType.WHATSAPP_CALL -> whatsappCall(a.str("phone")!!, a.bool("video") ?: false)
        ActionType.SEND_EMAIL -> sendEmail(a.str("to")!!, a.str("subject"), a.str("body"), a.str("cc"))
        ActionType.OPEN_CONTACT -> openContact(a.str("name")!!)
        // ------------------------------------------------------------ media and files
        ActionType.MEDIA_CONTROL -> mediaControl(a.str("command")!!)
        ActionType.RECORD_AUDIO -> recordAudio(a.int("seconds")!!, a.str("file_name"))
        ActionType.DOWNLOAD_FILE -> download(a.str("url")!!, a.str("file_name"), Environment.DIRECTORY_DOWNLOADS)
        ActionType.DOWNLOAD_AUDIO -> download(a.str("url")!!, a.str("file_name"), Environment.DIRECTORY_MUSIC)
        ActionType.INSTALL_APK -> installApk(a.str("path")!!)
        ActionType.LIST_FILES -> listFiles(a.str("path")!!)
        ActionType.MOVE_FILE -> fileOp("move", "mv -f ${q(a.str("source")!!)} ${q(a.str("destination")!!)}", a.str("destination")!!, mustExist = true, gone = a.str("source"))
        ActionType.COPY_FILE -> fileOp("copy", "cp -rf ${q(a.str("source")!!)} ${q(a.str("destination")!!)}", a.str("destination")!!, mustExist = true)
        ActionType.RENAME_FILE -> renameFile(a.str("path")!!, a.str("new_name")!!)
        ActionType.DELETE_FILE -> fileOp("delete", "rm -rf ${q(a.str("path")!!)}", a.str("path")!!, mustExist = false)
        ActionType.CREATE_FOLDER -> fileOp("create_folder", "mkdir -p ${q(a.str("path")!!)}", a.str("path")!!, mustExist = true)
        // ------------------------------------------------------------ social
        ActionType.INSTAGRAM_POST -> instagramPost(a.str("image_path")!!, a.str("caption"))
        ActionType.INSTAGRAM_DM -> instagramDm(a.str("username")!!, a.str("message")!!)
        ActionType.X_SEARCH -> openUrl("https://x.com/search?q=" + enc(a.str("query")!!), preferPackage = X_PACKAGE)
        ActionType.X_POST -> xPost(a.str("text")!!)
        // ------------------------------------------------------------ assistant (terminal ones are ended by the loop)
        ActionType.ASK_USER -> { speaker.say(a.str("question")!!); ActionOutcome.ok() }
        ActionType.PAUSE_FOR_USER -> { speaker.say(a.str("message")!!); ActionOutcome.ok() }
        ActionType.SPEAK -> { speaker.say(a.str("text")!!); ActionOutcome.ok() }
        ActionType.NOTIFY -> notify(a.str("title")!!, a.str("text"))
        ActionType.FINISH -> ActionOutcome.ok()
        // ------------------------------------------------------------ root
        ActionType.SHELL_ROOT -> shellRoot(a.str("command")!!, (a.int("timeout_ms") ?: 30_000).toLong())
    }

    // ================================================================ helpers

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun data(vararg pairs: Pair<String, Any?>): JsonElement = buildJsonObject {
        for ((k, v) in pairs) when (v) {
            null -> {}
            is String -> put(k, v)
            is Number -> put(k, v)
            is Boolean -> put(k, v)
            is JsonElement -> put(k, v)
            is List<*> -> put(k, JsonArray(v.map { JsonPrimitive(it.toString()) }))
            else -> put(k, v.toString())
        }
    }

    private fun requireHands(): ScreenHands =
        hands() ?: throw IllegalStateException("the Accessibility Service is not enabled")

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun start(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        hands()?.let { if (it.launch(intent)) return true }
        return try {
            context.startActivity(intent); true
        } catch (e: Exception) {
            false
        }
    }

    private fun isInstalled(pkg: String): Boolean = try {
        pm.getPackageInfo(pkg, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Polls the live tree until [predicate] holds or [timeoutMs] passes. */
    private suspend fun waitForNodes(timeoutMs: Long, predicate: (ScreenNodes) -> Boolean): ScreenNodes? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            hands()?.nodes()?.let { if (predicate(it)) return it }
            delay(150)
        }
        return null
    }

    private suspend fun waitForPackage(pkg: String, timeoutMs: Long = 4_000): Boolean =
        waitForNodes(timeoutMs) { it.packageName == pkg } != null

    private suspend fun clickNode(h: ScreenHands, nodes: List<UiNode>, node: UiNode, long: Boolean = false, durationMs: Long = 800): Boolean {
        if (long) {
            if (node.lc && h.longClick(node.id)) return true
            return h.longPress(node.centerX, node.centerY, durationMs)
        }
        if (node.c && h.click(node.id)) return true
        return h.tap(node.centerX, node.centerY)
    }

    /** Finds a control by any of [labels] (text/desc/hint) and clicks it, waiting up to [timeoutMs]. */
    private suspend fun clickByLabels(labels: List<String>, pkg: String?, timeoutMs: Long): Boolean {
        val h = requireHands()
        val snap = waitForNodes(timeoutMs) { s ->
            (pkg == null || s.packageName == pkg) && labels.any { NodeMatcher.find(s.nodes, it, exact = true).isNotEmpty() }
        } ?: return false
        for (l in labels) {
            val n = NodeMatcher.resolve(snap.nodes, l, exact = true) ?: continue
            return clickNode(h, snap.nodes, n)
        }
        return false
    }

    // ================================================================ apps and navigation

    private fun launchableApps(): List<AppResolver.AppEntry> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0)).map {
            AppResolver.AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName)
        }.distinctBy { it.packageName }
    }

    private suspend fun openApp(query: String): ActionOutcome {
        val apps = launchableApps()
        val installed = apps.map { it.packageName }.toMutableSet()
        if (isInstalled(query.trim())) installed += query.trim()
        val pkg = AppResolver.resolve(query, apps, installed, ownPackage)
            ?: return ActionOutcome.fail("no installed app matches '$query'")
        val intent = if (pkg == AppResolver.SYSTEM_SETTINGS_PACKAGE) {
            Intent(Settings.ACTION_SETTINGS).setPackage(AppResolver.SYSTEM_SETTINGS_PACKAGE)
        } else {
            pm.getLaunchIntentForPackage(pkg) ?: return ActionOutcome.fail("$pkg has no launcher activity")
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (!start(intent)) {
            val r = root.run("monkey -p ${q(pkg)} -c android.intent.category.LAUNCHER 1")
            if (!r.ok) return ActionOutcome.fail("could not launch $pkg")
        }
        val shown = waitForPackage(pkg)
        return if (shown || hands() == null) ActionOutcome.ok(data("package" to pkg))
        else ActionOutcome.fail("launched $pkg but it is not in the foreground", data("package" to pkg))
    }

    private suspend fun openUrl(url: String, preferPackage: String? = CHROME_PACKAGE): ActionOutcome {
        val uri = Uri.parse(if (url.contains("://")) url else "https://$url")
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        if (preferPackage != null && isInstalled(preferPackage)) intent.setPackage(preferPackage)
        if (!start(intent)) {
            intent.setPackage(null)
            if (!start(intent)) return ActionOutcome.fail("no app can open $uri")
        }
        delay(400)
        return ActionOutcome.ok(data("url" to uri.toString(), "package" to intent.`package`))
    }

    private suspend fun openProfile(platform: String, username: String): ActionOutcome {
        val u = username.trim().removePrefix("@")
        val (url, pkg) = when (platform) {
            "instagram" -> "https://www.instagram.com/${enc(u)}/" to INSTAGRAM_PACKAGE
            "x" -> "https://x.com/${enc(u)}" to X_PACKAGE
            "telegram" -> "https://t.me/${enc(u)}" to "org.telegram.messenger"
            "whatsapp" -> "https://wa.me/${u.filter { it.isDigit() }}" to WHATSAPP_PACKAGE
            "youtube" -> "https://www.youtube.com/@${enc(u)}" to "com.google.android.youtube"
            "tiktok" -> "https://www.tiktok.com/@${enc(u)}" to "com.zhiliaoapp.musically"
            "linkedin" -> "https://www.linkedin.com/in/${enc(u)}" to "com.linkedin.android"
            "facebook" -> "https://www.facebook.com/${enc(u)}" to "com.facebook.katana"
            "github" -> "https://github.com/${enc(u)}" to "com.github.android"
            else -> return ActionOutcome.fail("unknown platform $platform")
        }
        return openUrl(url, preferPackage = if (isInstalled(pkg)) pkg else CHROME_PACKAGE)
    }

    private fun listApps(): ActionOutcome {
        val apps = launchableApps().sortedBy { it.label.lowercase() }
        return ActionOutcome.ok(buildJsonObject {
            put("count", apps.size)
            put("apps", buildJsonArray { apps.forEach { add(buildJsonObject { put("label", it.label); put("package", it.packageName) }) } })
        })
    }

    private suspend fun global(g: GlobalAction): ActionOutcome {
        val ok = requireHands().global(g)
        delay(250)
        return if (ok) ActionOutcome.ok() else ActionOutcome.fail("global action $g was rejected")
    }

    private suspend fun closeAllApps(): ActionOutcome {
        val h = requireHands()
        h.global(GlobalAction.RECENTS)
        val snap = waitForNodes(2_500) { RecentsCloser.findCloseAll(it.nodes) != null || RecentsCloser.EMPTY_LABELS.any { l -> NodeMatcher.find(it.nodes, l).isNotEmpty() } }
        if (snap != null) {
            val btn = RecentsCloser.findCloseAll(snap.nodes)
            if (btn == null) {
                h.global(GlobalAction.HOME)
                return ActionOutcome.ok(data("method" to "recents", "verified_empty" to true, "note" to "recents was already empty"))
            }
            clickNode(h, snap.nodes, btn)
            delay(700)
            // verify: reopen recents and check that the list is empty
            h.global(GlobalAction.RECENTS)
            val after = waitForNodes(2_000) { RecentsCloser.isEmpty(it.nodes) }
            h.global(GlobalAction.HOME)
            if (after != null) return ActionOutcome.ok(data("method" to "close_all_button", "verified_empty" to true))
        } else {
            h.global(GlobalAction.HOME)
        }
        // fallback: root am force-stop sweep of user apps
        val list = root.run("pm list packages -3")
        if (!list.ok) return ActionOutcome.fail("Close all not found and root is unavailable: ${list.stderr}")
        val keep = setOf(ownPackage) + defaultHomeAndIme()
        val pkgs = list.stdout.lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() && it !in keep }
        val cmd = pkgs.joinToString("; ") { "am force-stop ${q(it)}" }
        val r = if (cmd.isNotEmpty()) root.run(cmd, 60_000) else RootShell.Result("", "", 0)
        h.global(GlobalAction.RECENTS)
        val verified = waitForNodes(2_000) { RecentsCloser.isEmpty(it.nodes) } != null
        h.global(GlobalAction.HOME)
        return if (r.ok) ActionOutcome.ok(data("method" to "root_force_stop", "stopped" to pkgs.size, "verified_empty" to verified))
        else ActionOutcome.fail("force-stop sweep failed: exit ${r.exitCode} ${r.stderr.take(200)}")
    }

    private fun defaultHomeAndIme(): Set<String> {
        val out = mutableSetOf<String>()
        pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.ResolveInfoFlags.of(0))
            ?.activityInfo?.packageName?.let { out += it }
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')?.let { out += it }
        return out
    }

    // ================================================================ screen

    private suspend fun readScreen(screenshot: Boolean): ActionOutcome {
        val o = observer.observe()
        val payload = buildJsonObject {
            put("package", o.packageName)
            put("nodes", o.nodes.size)
            put("secure", o.secure)
            put("screenshot", when {
                o.screenshotJpeg != null && !o.secure && !o.screenshotBlack -> "captured ${o.screenshotJpeg.size} bytes"
                o.secure || o.screenshotBlack -> "protected screen: black frame withheld, interface text only"
                else -> "unavailable (screen capture permission not granted)"
            })
        }
        if (screenshot && o.screenshotJpeg == null && !o.secure && !o.screenshotBlack) {
            return ActionOutcome.fail("screenshot unavailable: screen capture permission not granted", payload).withObservation(o)
        }
        return ActionOutcome.ok(payload).withObservation(o)
    }

    private suspend fun gesture(name: String, block: suspend (ScreenHands) -> Boolean): ActionOutcome {
        val ok = block(requireHands())
        return if (ok) ActionOutcome.ok() else ActionOutcome.fail("$name gesture was cancelled by the system")
    }

    private suspend fun tapText(text: String, index: Int, exact: Boolean, long: Boolean, durationMs: Long): ActionOutcome {
        val h = requireHands()
        val snap = h.nodes() ?: return ActionOutcome.fail("no interface tree available")
        val target = NodeMatcher.resolve(snap.nodes, text, index, exact, long)
            ?: return ActionOutcome.fail("no element matches '$text' (text, description or hint)")
        val ok = clickNode(h, snap.nodes, target, long, durationMs)
        return if (ok) ActionOutcome.ok(data("tapped" to (target.text ?: target.desc ?: target.hint ?: target.cls), "bounds" to target.b.toString()))
        else ActionOutcome.fail("tap on '$text' failed")
    }

    private suspend fun scroll(direction: String, targetText: String?, amount: Double): ActionOutcome {
        val h = requireHands()
        val snap = h.nodes() ?: return ActionOutcome.fail("no interface tree available")
        val c = ScrollMath.container(snap.nodes, targetText)
        val (l, t, r, b) = if (c != null) listOf(c.left, c.top, c.right, c.bottom)
        else listOf(0, snap.height / 6, snap.width, snap.height * 5 / 6)
        val g = ScrollMath.gesture(l, t, r, b, direction, amount)
        val ok = h.swipe(g.x1, g.y1, g.x2, g.y2, g.durationMs)
        return if (ok) ActionOutcome.ok(data("container" to (c?.b?.toString() ?: "screen"), "from" to "${g.x1},${g.y1}", "to" to "${g.x2},${g.y2}"))
        else ActionOutcome.fail("scroll gesture was cancelled")
    }

    private fun focusedEditable(s: ScreenNodes): UiNode? =
        s.focusedId?.let { id -> s.nodes.firstOrNull { it.id == id && it.e } } ?: s.nodes.firstOrNull { it.e && it.f }

    private suspend fun ensureFocusedField(field: String?): Pair<ScreenHands, UiNode>? {
        val h = requireHands()
        val snap = h.nodes() ?: return null
        if (field.isNullOrBlank()) focusedEditable(snap)?.let { return h to it }
        val target = if (!field.isNullOrBlank()) NodeMatcher.find(snap.nodes, field, editableOnly = true).firstOrNull()
            ?: NodeMatcher.find(snap.nodes, field).firstOrNull()
        else snap.nodes.filter { it.e && it.width > 0 }.minByOrNull { it.top }
        target ?: return null
        // tap the intended field first, then use the field that now has input focus
        if (!h.focus(target.id)) h.tap(target.centerX, target.centerY)
        val after = waitForNodes(1_200) { s -> focusedEditable(s) != null } ?: return if (target.e) h to target else null
        return h to focusedEditable(after)!!
    }

    private suspend fun typeText(text: String, field: String?, append: Boolean): ActionOutcome {
        val (h, node) = ensureFocusedField(field) ?: return ActionOutcome.fail("no editable field is focused or matches '${field.orEmpty()}'")
        val existing = node.text?.takeIf { it != node.hint }.orEmpty()
        val value = if (append) existing + text else text
        if (h.setText(node.id, value)) return ActionOutcome.ok(data("field" to (node.hint ?: node.desc ?: node.viewId ?: "focused field")))
        // node action refused (some web views): type through the input method as root
        val r = root.run("input text ${q(text.replace(" ", "%s"))}")
        return if (r.ok) ActionOutcome.ok(data("method" to "root_input")) else ActionOutcome.fail("could not set text: ${r.stderr.take(160)}")
    }

    private suspend fun clearText(field: String?): ActionOutcome {
        val (h, node) = ensureFocusedField(field) ?: return ActionOutcome.fail("no editable field to clear")
        return if (h.setText(node.id, "")) ActionOutcome.ok() else ActionOutcome.fail("clear_text was refused by the field")
    }

    private suspend fun submit(): ActionOutcome {
        val h = requireHands()
        val node = h.nodes()?.let { focusedEditable(it) }
        if (node != null && h.imeEnter(node.id)) return ActionOutcome.ok(data("method" to "ime_enter"))
        val r = root.run("input keyevent ${KeyEvent.KEYCODE_ENTER}")
        return if (r.ok) ActionOutcome.ok(data("method" to "root_keyevent")) else ActionOutcome.fail("submit failed: no focused field and root unavailable")
    }

    private suspend fun pressKey(key: String): ActionOutcome {
        when (key) {
            "back" -> return global(GlobalAction.BACK)
            "home" -> return global(GlobalAction.HOME)
            "recents" -> return global(GlobalAction.RECENTS)
            "enter" -> return submit()
            "volume_up", "volume_down", "volume_mute" -> {
                val am = context.getSystemService(AudioManager::class.java)
                val dir = when (key) { "volume_up" -> AudioManager.ADJUST_RAISE; "volume_down" -> AudioManager.ADJUST_LOWER; else -> AudioManager.ADJUST_TOGGLE_MUTE }
                am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
                return ActionOutcome.ok()
            }
            "media_play_pause" -> return mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
        val code = when (key) {
            "tab" -> KeyEvent.KEYCODE_TAB
            "delete" -> KeyEvent.KEYCODE_DEL
            "space" -> KeyEvent.KEYCODE_SPACE
            "escape" -> KeyEvent.KEYCODE_ESCAPE
            "search" -> KeyEvent.KEYCODE_SEARCH
            "menu" -> KeyEvent.KEYCODE_MENU
            "power" -> KeyEvent.KEYCODE_POWER
            "camera" -> KeyEvent.KEYCODE_CAMERA
            "dpad_up" -> KeyEvent.KEYCODE_DPAD_UP
            "dpad_down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "dpad_left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "dpad_right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> return ActionOutcome.fail("unknown key $key")
        }
        val r = root.run("input keyevent $code")
        return if (r.ok) ActionOutcome.ok() else ActionOutcome.fail("key $key needs root: ${r.stderr.take(160)}")
    }

    // ================================================================ device

    private fun battery(): JsonElement {
        val bm = context.getSystemService(BatteryManager::class.java)
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return buildJsonObject {
            put("level_percent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            put("charging", bm.isCharging)
            put("plugged", when (plugged) { BatteryManager.BATTERY_PLUGGED_AC -> "ac"; BatteryManager.BATTERY_PLUGGED_USB -> "usb"; BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"; else -> "none" })
            temp?.let { put("temperature_c", it / 10.0) }
        }
    }

    private suspend fun deviceState(): ActionOutcome {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val am = context.getSystemService(AudioManager::class.java)
        val cr = context.contentResolver
        val rootOk = root.probe()
        return ActionOutcome.ok(buildJsonObject {
            put("battery", battery())
            put("network", when {
                caps == null -> "none"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                else -> "other"
            })
            put("internet", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            put("wifi_on", Settings.Global.getInt(cr, Settings.Global.WIFI_ON, 0) != 0)
            put("bluetooth_on", Settings.Global.getInt(cr, Settings.Global.BLUETOOTH_ON, 0) != 0)
            put("airplane_mode", Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) != 0)
            put("ringer_mode", when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" })
            put("media_volume", "${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
            put("ring_volume", "${am.getStreamVolume(AudioManager.STREAM_RING)}/${am.getStreamMaxVolume(AudioManager.STREAM_RING)}")
            put("brightness", Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1))
            put("auto_rotate", Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) != 0)
            put("foreground_package", hands()?.nodes()?.packageName ?: "unknown")
            put("root_available", rootOk)
            put("accessibility_connected", hands() != null)
        })
    }

    private suspend fun setSetting(ns: String, key: String, value: String): ActionOutcome {
        val r = root.run("settings put $ns ${q(key)} ${q(value)}")
        if (!r.ok) return ActionOutcome.fail("settings put failed: exit ${r.exitCode} ${r.stderr.take(160)}")
        val check = root.run("settings get $ns ${q(key)}")
        return if (check.stdout.trim() == value) ActionOutcome.ok(data("verified" to true))
        else ActionOutcome.fail("value did not stick: now '${check.stdout.trim()}'")
    }

    private suspend fun scan(path: String, mime: String?): Uri? = suspendCancellableCoroutine { cont ->
        MediaScannerConnection.scanFile(context, arrayOf(path), mime?.let { arrayOf(it) }) { _, uri -> if (cont.isActive) cont.resume(uri) }
    }

    /** Files outside shared storage are copied to [publicDir] with root so MediaStore can index them. */
    private suspend fun shareable(path: String, publicDir: String): String? {
        val sdcard = Environment.getExternalStorageDirectory().absolutePath
        if (path.startsWith(sdcard) || path.startsWith("/sdcard/") || path.startsWith("/storage/")) return path
        val dest = "$sdcard/$publicDir/Jarvis/${File(path).name}"
        val r = root.run("mkdir -p ${q(File(dest).parent!!)} && cp -f ${q(path)} ${q(dest)} && chmod 666 ${q(dest)}")
        return if (r.ok) dest else null
    }

    private suspend fun setRingtone(path: String, type: String): ActionOutcome {
        val local = shareable(path, Environment.DIRECTORY_RINGTONES) ?: return ActionOutcome.fail("cannot reach $path")
        val uri = scan(local, null) ?: return ActionOutcome.fail("media scanner could not index $local")
        val key = when (type) { "notification" -> Settings.System.NOTIFICATION_SOUND; "alarm" -> Settings.System.ALARM_ALERT; else -> Settings.System.RINGTONE }
        return setSetting("system", key, uri.toString())
    }

    private suspend fun toggle(target: String, on: Boolean): ActionOutcome {
        val en = if (on) "enable" else "disable"
        val cmd = when (target) {
            "wifi" -> "svc wifi $en"
            "bluetooth" -> "svc bluetooth $en"
            "mobile_data" -> "svc data $en"
            "airplane_mode" -> "cmd connectivity airplane-mode $en"
            "location" -> "cmd location set-location-enabled $on"
            "do_not_disturb" -> "cmd notification set_dnd ${if (on) "on" else "off"}"
            "auto_rotate" -> "settings put system accelerometer_rotation ${if (on) 1 else 0}"
            "nfc" -> "svc nfc $en"
            "battery_saver" -> "cmd power set-mode ${if (on) 1 else 0}"
            "flashlight" -> return flashlight(on)
            else -> return ActionOutcome.fail("unknown toggle $target")
        }
        val r = root.run(cmd)
        return if (r.ok) ActionOutcome.ok(data("target" to target, "state" to if (on) "on" else "off"))
        else ActionOutcome.fail("toggle $target failed: exit ${r.exitCode} ${r.stderr.take(160)}")
    }

    private fun flashlight(on: Boolean): ActionOutcome {
        val cam = context.getSystemService(CameraManager::class.java)
        val id = cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return ActionOutcome.fail("no camera with a flash")
        cam.setTorchMode(id, on)
        return ActionOutcome.ok(data("target" to "flashlight", "state" to if (on) "on" else "off"))
    }

    private suspend fun setAlarm(hour: Int, minute: Int, label: String?, days: List<Int>): ActionOutcome {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        if (days.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        return if (start(i)) ActionOutcome.ok(data("time" to "%02d:%02d".format(hour, minute)))
        else ActionOutcome.fail("no clock app accepts alarms")
    }

    private suspend fun setTimer(seconds: Int, label: String?): ActionOutcome {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        return if (start(i)) ActionOutcome.ok(data("seconds" to seconds)) else ActionOutcome.fail("no clock app accepts timers")
    }

    private fun parseLocal(s: String): Long {
        val zone = ZoneId.systemDefault()
        return if (s.length <= 10) LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli()
        else LocalDateTime.parse(s.take(19).let { if (it.length == 16) "$it:00" else it }).atZone(zone).toInstant().toEpochMilli()
    }

    private suspend fun addCalendarEvent(a: Action): ActionOutcome {
        val allDay = a.bool("all_day") ?: false
        val start = parseLocal(a.str("start")!!)
        val end = a.str("end")?.let { parseLocal(it) } ?: (start + if (allDay) 86_400_000L else 3_600_000L)
        if (granted(Manifest.permission.WRITE_CALENDAR) && granted(Manifest.permission.READ_CALENDAR)) {
            val cr = context.contentResolver
            val calId = cr.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null,
                "${CalendarContract.Calendars.IS_PRIMARY} DESC",
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            if (calId != null) {
                val v = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calId)
                    put(CalendarContract.Events.TITLE, a.str("title"))
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, end)
                    put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
                    put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
                    a.str("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
                    a.str("description")?.let { put(CalendarContract.Events.DESCRIPTION, it) }
                }
                val uri = cr.insert(CalendarContract.Events.CONTENT_URI, v)
                return if (uri != null) ActionOutcome.ok(data("event" to uri.toString(), "calendar_id" to calId))
                else ActionOutcome.fail("calendar provider refused the event")
            }
        }
        // no calendar permission or no writable calendar: open the event editor pre-filled; the loop taps Save
        val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            .putExtra(CalendarContract.Events.TITLE, a.str("title"))
        a.str("location")?.let { i.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
        a.str("description")?.let { i.putExtra(CalendarContract.Events.DESCRIPTION, it) }
        return if (start(i)) ActionOutcome.ok(data("method" to "editor_opened", "next" to "tap Save in the calendar editor"))
        else ActionOutcome.fail("no calendar app")
    }

    private suspend fun copyToClipboard(text: String): ActionOutcome = withContext(Dispatchers.Main) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Jarvis", text))
        ActionOutcome.ok()
    }

    private suspend fun shareText(text: String, pkg: String?): ActionOutcome {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val i = if (pkg != null) send.setPackage(pkg) else Intent.createChooser(send, null)
        return if (start(i)) ActionOutcome.ok() else ActionOutcome.fail("no app can share text" + (pkg?.let { " ($it)" } ?: ""))
    }

    private suspend fun openSettingsPage(page: String, pkg: String?): ActionOutcome {
        val action = when (page) {
            "main" -> Settings.ACTION_SETTINGS
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "app_details" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "notifications" -> Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
            "date_time" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "about" -> Settings.ACTION_DEVICE_INFO_SETTINGS
            "data_usage" -> Settings.ACTION_DATA_USAGE_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "airplane_mode" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "default_apps" -> Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
            "overlay" -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            else -> return ActionOutcome.fail("unknown settings page $page")
        }
        val i = Intent(action)
        if (page == "app_details" || (page == "overlay" && pkg != null)) {
            i.data = Uri.parse("package:" + (pkg ?: return ActionOutcome.fail("app_details needs 'package'")))
        }
        return if (start(i)) ActionOutcome.ok(data("page" to page)) else ActionOutcome.fail("settings page $page is not available")
    }

    // ================================================================ comms

    data class ContactHit(val id: Long, val name: String, val number: String?)

    /** Looks a contact up by name: ContactsContract when READ_CONTACTS is granted, root `content query` otherwise. */
    private suspend fun findContact(name: String): ContactHit? {
        if (granted(Manifest.permission.READ_CONTACTS)) {
            val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) return ContactHit(c.getLong(0), c.getString(1), c.getString(2)) }
            context.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(name)),
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME), null, null, null,
            )?.use { c -> if (c.moveToFirst()) return ContactHit(c.getLong(0), c.getString(1), null) }
            return null
        }
        val r = root.run("content query --uri content://com.android.contacts/data/phones --projection contact_id:display_name:data1")
        if (!r.ok) return null
        val target = NodeMatcher.normalize(name)
        val rows = r.stdout.lines().mapNotNull { line ->
            val id = Regex("contact_id=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            val n = Regex("display_name=(.*?), data1=").find(line)?.groupValues?.get(1) ?: return@mapNotNull null
            val num = Regex("data1=(.*)$").find(line)?.groupValues?.get(1)?.trim()
            ContactHit(id, n, num)
        }
        return rows.firstOrNull { NodeMatcher.normalize(it.name) == target }
            ?: rows.firstOrNull { NodeMatcher.normalize(it.name).contains(target) }
    }

    private suspend fun resolveNumber(number: String?, contact: String?): Pair<String?, String?> {
        if (!number.isNullOrBlank()) return number to null
        if (contact.isNullOrBlank()) return null to "give a number or a contact"
        val hit = findContact(contact) ?: return null to "no contact named '$contact'"
        return (hit.number ?: return null to "contact '${hit.name}' has no phone number") to null
    }

    private suspend fun call(number: String?, contact: String?): ActionOutcome {
        val (num, err) = resolveNumber(number, contact)
        num ?: return ActionOutcome.fail(err!!)
        val uri = Uri.fromParts("tel", num, null)
        if (granted(Manifest.permission.CALL_PHONE) && start(Intent(Intent.ACTION_CALL, uri))) return ActionOutcome.ok(data("number" to num))
        val r = root.run("am start -a android.intent.action.CALL -d ${q(uri.toString())}")
        if (r.ok) return ActionOutcome.ok(data("number" to num, "method" to "root"))
        return if (start(Intent(Intent.ACTION_DIAL, uri))) ActionOutcome.ok(data("number" to num, "method" to "dialer_opened", "next" to "tap the call button"))
        else ActionOutcome.fail("could not place the call")
    }

    private suspend fun sendSms(number: String?, contact: String?, message: String): ActionOutcome {
        val (num, err) = resolveNumber(number, contact)
        num ?: return ActionOutcome.fail(err!!)
        if (granted(Manifest.permission.SEND_SMS)) {
            val sms = context.getSystemService(SmsManager::class.java)
            val parts = sms.divideMessage(message)
            if (parts.size > 1) sms.sendMultipartTextMessage(num, null, parts, null, null) else sms.sendTextMessage(num, null, message, null, null)
            return ActionOutcome.ok(data("number" to num, "parts" to parts.size))
        }
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", message)
        if (!start(i)) return ActionOutcome.fail("no messaging app")
        val sent = clickByLabels(SEND_LABELS, null, 5_000)
        return if (sent) ActionOutcome.ok(data("number" to num, "method" to "messages_app"))
        else ActionOutcome.ok(data("number" to num, "method" to "composer_opened", "next" to "tap the send button"))
    }

    private suspend fun sendWhatsapp(phone: String, message: String): ActionOutcome {
        if (!isInstalled(WHATSAPP_PACKAGE)) return ActionOutcome.fail("WhatsApp is not installed")
        val digits = phone.filter { it.isDigit() }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=${enc(message)}")).setPackage(WHATSAPP_PACKAGE)
        if (!start(i)) return ActionOutcome.fail("could not open WhatsApp chat")
        if (!waitForPackage(WHATSAPP_PACKAGE, 6_000)) return ActionOutcome.fail("WhatsApp did not open")
        val sent = clickByLabels(SEND_LABELS, WHATSAPP_PACKAGE, 6_000)
        if (!sent) return ActionOutcome.fail("WhatsApp chat opened but the Send button was not found")
        // verify: the composer no longer holds the message
        val cleared = waitForNodes(2_000) { s -> s.nodes.none { it.e && it.text == message } } != null
        return if (cleared) ActionOutcome.ok(data("phone" to digits, "sent" to true))
        else ActionOutcome.fail("Send was tapped but the message is still in the composer")
    }

    private suspend fun whatsappCall(phone: String, video: Boolean): ActionOutcome {
        if (!isInstalled(WHATSAPP_PACKAGE)) return ActionOutcome.fail("WhatsApp is not installed")
        val digits = phone.filter { it.isDigit() }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits")).setPackage(WHATSAPP_PACKAGE)
        if (!start(i)) return ActionOutcome.fail("could not open WhatsApp chat")
        val labels = if (video) listOf("Video call", "تماس تصویری") else listOf("Voice call", "Call", "تماس صوتی")
        val tapped = clickByLabels(labels, WHATSAPP_PACKAGE, 6_000)
        if (!tapped) return ActionOutcome.fail("chat opened but the ${if (video) "video" else "voice"} call button was not found")
        // WhatsApp may ask "Start voice call?" once
        clickByLabels(listOf("Call", "Start call", "تماس", "شروع تماس"), WHATSAPP_PACKAGE, 1_500)
        return ActionOutcome.ok(data("phone" to digits, "video" to video))
    }

    private suspend fun sendEmail(to: String, subject: String?, body: String?, cc: String?): ActionOutcome {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, to.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray())
        subject?.let { i.putExtra(Intent.EXTRA_SUBJECT, it) }
        body?.let { i.putExtra(Intent.EXTRA_TEXT, it) }
        cc?.let { i.putExtra(Intent.EXTRA_CC, it.split(',', ';').map { s -> s.trim() }.toTypedArray()) }
        if (GMAIL_PACKAGE.let(::isInstalled)) i.setPackage(GMAIL_PACKAGE)
        if (!start(i)) {
            i.setPackage(null)
            if (!start(i)) return ActionOutcome.fail("no email app")
        }
        val sent = clickByLabels(SEND_LABELS, i.`package`, 6_000)
        return if (sent) ActionOutcome.ok(data("to" to to, "sent" to true))
        else ActionOutcome.fail("email composer opened but the Send button was not found")
    }

    private suspend fun openContact(name: String): ActionOutcome {
        val hit = findContact(name) ?: return ActionOutcome.fail("no contact named '$name'")
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, hit.id.toString())
        return if (start(Intent(Intent.ACTION_VIEW, uri))) ActionOutcome.ok(data("contact" to hit.name))
        else ActionOutcome.fail("no contacts app")
    }

    // ================================================================ media and files

    private fun mediaKey(code: Int): ActionOutcome {
        val am = context.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return ActionOutcome.ok()
    }

    private fun mediaControl(cmd: String): ActionOutcome {
        val am = context.getSystemService(AudioManager::class.java)
        return when (cmd) {
            "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "play_pause" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "stop" -> mediaKey(KeyEvent.KEYCODE_MEDIA_STOP)
            "volume_up" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); ActionOutcome.ok() }
            "volume_down" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); ActionOutcome.ok() }
            "mute" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0); ActionOutcome.ok() }
            "unmute" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0); ActionOutcome.ok() }
            else -> ActionOutcome.fail("unknown media command $cmd")
        }
    }

    /** Records from the session's capture pipeline (the only microphone consumer) into Music/Jarvis. */
    private suspend fun recordAudio(seconds: Int, fileName: String?): ActionOutcome {
        val buffer = ByteArrayOutputStream()
        val targetBytes = seconds * AudioCapture.SAMPLE_RATE * 2
        val done = CompletableDeferred<Unit>()
        val listener: (ByteArray, Float) -> Unit = { pcm, _ ->
            synchronized(buffer) {
                if (buffer.size() < targetBytes) buffer.write(pcm)
                if (buffer.size() >= targetBytes) done.complete(Unit)
            }
        }
        val own: AudioCapture?
        val tap: MicTap = if (mic != null && mic.isActive) { own = null; mic } else {
            own = AudioCapture()
            if (!own.start()) return ActionOutcome.fail("microphone unavailable")
            own
        }
        tap.addFrameListener(listener)
        try {
            withTimeoutOrNull(seconds * 1000L + 3_000) { done.await() }
        } finally {
            tap.removeFrameListener(listener)
            own?.stop()
        }
        val pcm = synchronized(buffer) { buffer.toByteArray() }
        if (pcm.isEmpty()) return ActionOutcome.fail("no audio captured")
        val name = (fileName?.takeIf { it.isNotBlank() } ?: "jarvis_${System.currentTimeMillis()}").let { if (it.endsWith(".wav")) it else "$it.wav" }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Jarvis")
        }
        val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: return ActionOutcome.fail("could not create the audio file")
        context.contentResolver.openOutputStream(uri)?.use { it.write(Pcm.wav(pcm, AudioCapture.SAMPLE_RATE)) }
        return ActionOutcome.ok(data("file" to "${Environment.DIRECTORY_MUSIC}/Jarvis/$name", "seconds" to pcm.size / (AudioCapture.SAMPLE_RATE * 2)))
    }

    private suspend fun download(url: String, fileName: String?, dir: String): ActionOutcome {
        val uri = Uri.parse(url)
        val name = fileName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "download_${System.currentTimeMillis()}"
        val dm = context.getSystemService(DownloadManager::class.java)
        val id = dm.enqueue(
            DownloadManager.Request(uri)
                .setDestinationInExternalPublicDir(dir, name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setTitle(name)
        )
        val deadline = System.currentTimeMillis() + DOWNLOAD_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (c.moveToFirst()) {
                    when (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_SUCCESSFUL -> return ActionOutcome.ok(data("file" to "$dir/$name", "bytes" to c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))))
                        DownloadManager.STATUS_FAILED -> return ActionOutcome.fail("download failed, reason ${c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))}")
                    }
                }
            }
            delay(500)
        }
        return ActionOutcome.ok(data("file" to "$dir/$name", "status" to "still downloading", "download_id" to id))
    }

    private suspend fun installApk(path: String): ActionOutcome {
        val r = root.run("sz=\$(stat -c %s ${q(path)}) && cat ${q(path)} | pm install -r -S \$sz", 180_000)
        return if (r.ok && r.stdout.contains("Success")) ActionOutcome.ok(data("output" to r.stdout.take(200)))
        else ActionOutcome.fail("pm install failed: exit ${r.exitCode} ${(r.stdout + " " + r.stderr).take(240)}")
    }

    private suspend fun listFiles(path: String): ActionOutcome {
        val r = root.run("ls -la ${q(path)}")
        if (r.ok) return ActionOutcome.ok(data("path" to path, "listing" to r.stdout.take(8_000)))
        val f = File(path)
        val kids = f.listFiles() ?: return ActionOutcome.fail("cannot list $path: ${r.stderr.take(160)}")
        return ActionOutcome.ok(buildJsonObject {
            put("path", path)
            put("entries", buildJsonArray { kids.sortedBy { it.name }.forEach { add(JsonPrimitive((if (it.isDirectory) "d " else "f ") + it.name + if (it.isFile) " ${it.length()}" else "")) } })
        })
    }

    private suspend fun fileOp(op: String, command: String, checkPath: String, mustExist: Boolean, gone: String? = null): ActionOutcome {
        val verify = buildString {
            append(if (mustExist) "test -e ${q(checkPath)}" else "test ! -e ${q(checkPath)}")
            gone?.let { append(" && test ! -e ${q(it)}") }
        }
        val r = root.run("$command && $verify")
        if (r.ok) return ActionOutcome.ok(data("op" to op, "path" to checkPath, "verified" to true))
        if (root.isAvailable == false) {
            // no root: the same operation on reachable storage through java.io
            val ok = when (op) {
                "create_folder" -> File(checkPath).mkdirs() || File(checkPath).isDirectory
                "delete" -> File(checkPath).deleteRecursively()
                else -> false
            }
            if (ok) return ActionOutcome.ok(data("op" to op, "path" to checkPath, "method" to "java_io"))
        }
        return ActionOutcome.fail("$op failed: exit ${r.exitCode} ${r.stderr.take(200)}")
    }

    private suspend fun renameFile(path: String, newName: String): ActionOutcome {
        if (newName.contains('/')) return ActionOutcome.fail("new_name must be a name, not a path")
        val dest = (File(path).parent ?: "/") + "/" + newName
        return fileOp("rename", "mv ${q(path)} ${q(dest)}", dest, mustExist = true, gone = path)
    }

    // ================================================================ social

    private suspend fun instagramPost(imagePath: String, caption: String?): ActionOutcome {
        if (!isInstalled(INSTAGRAM_PACKAGE)) return ActionOutcome.fail("Instagram is not installed")
        val local = shareable(imagePath, Environment.DIRECTORY_PICTURES) ?: return ActionOutcome.fail("cannot reach $imagePath")
        val uri = scan(local, null) ?: return ActionOutcome.fail("media scanner could not index $local")
        caption?.let { copyToClipboard(it) }
        val i = Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri).setPackage(INSTAGRAM_PACKAGE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        caption?.let { i.putExtra(Intent.EXTRA_TEXT, it) }
        if (!start(i)) return ActionOutcome.fail("Instagram did not accept the image")
        return ActionOutcome.ok(data("opened" to "instagram_share", "caption_on_clipboard" to (caption != null), "next" to "choose Feed, continue, paste the caption, tap Share"))
    }

    private suspend fun instagramDm(username: String, message: String): ActionOutcome {
        if (!isInstalled(INSTAGRAM_PACKAGE)) return ActionOutcome.fail("Instagram is not installed")
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://ig.me/m/${enc(username.removePrefix("@"))}")).setPackage(INSTAGRAM_PACKAGE)
        if (!start(i)) return ActionOutcome.fail("could not open the Instagram chat")
        if (!waitForPackage(INSTAGRAM_PACKAGE, 6_000)) return ActionOutcome.fail("Instagram did not open")
        val snap = waitForNodes(6_000) { s -> s.packageName == INSTAGRAM_PACKAGE && s.nodes.any { it.e } }
            ?: return ActionOutcome.fail("Instagram chat opened but no message field was found")
        val h = requireHands()
        val field = snap.nodes.filter { it.e }.maxByOrNull { it.top }!!
        h.focus(field.id)
        if (!h.setText(field.id, message)) return ActionOutcome.fail("could not type into the Instagram message field")
        val sent = clickByLabels(SEND_LABELS, INSTAGRAM_PACKAGE, 3_000)
        return if (sent) ActionOutcome.ok(data("username" to username)) else ActionOutcome.fail("message typed but the Send button was not found")
    }

    private suspend fun xPost(text: String): ActionOutcome {
        val pkg = if (isInstalled(X_PACKAGE)) X_PACKAGE else CHROME_PACKAGE
        val opened = openUrl("https://x.com/intent/post?text=" + enc(text), preferPackage = pkg)
        if (!opened.ok) return opened
        val posted = clickByLabels(listOf("Post", "POST", "پست", "ارسال", "Tweet"), null, 8_000)
        return if (posted) ActionOutcome.ok(data("posted" to true))
        else ActionOutcome.fail("composer opened with the text but the Post button was not found")
    }

    // ================================================================ assistant / root

    private fun notify(title: String, text: String?): ActionOutcome {
        if (!granted(Manifest.permission.POST_NOTIFICATIONS)) return ActionOutcome.fail("notification permission not granted")
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(NOTIFY_CHANNEL, "Jarvis messages", NotificationManager.IMPORTANCE_DEFAULT))
        val n = android.app.Notification.Builder(context, NOTIFY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), n)
        return ActionOutcome.ok()
    }

    private suspend fun shellRoot(command: String, timeoutMs: Long): ActionOutcome {
        val r = root.run(command, timeoutMs)
        val payload = buildJsonObject {
            put("exit_code", r.exitCode)
            put("stdout", r.stdout.take(8_000))
            put("stderr", r.stderr.take(2_000))
            if (r.timedOut) put("timed_out", true)
        }
        return if (r.ok) ActionOutcome.ok(payload) else ActionOutcome.fail("exit ${r.exitCode}", payload)
    }

    companion object {
        const val CHROME_PACKAGE = "com.android.chrome"
        const val WHATSAPP_PACKAGE = "com.whatsapp"
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        const val X_PACKAGE = "com.twitter.android"
        const val GMAIL_PACKAGE = "com.google.android.gm"
        const val NOTIFY_CHANNEL = "jarvis_messages"
        const val DOWNLOAD_WAIT_MS = 120_000L
        val SEND_LABELS = listOf("Send", "ارسال", "Send message", "ارسال پیام", "SEND")
    }
}
