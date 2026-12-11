package com.jarvis.core.action

import com.jarvis.core.fakes.FakeObserver.Companion.node
import com.jarvis.core.fakes.TestSchema.action
import com.jarvis.core.guard.DestructiveActionGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionCorrectnessTest {

    // ---------------------------------------------------------------- 9.4.1 open_app("Settings")

    private val apps = listOf(
        AppResolver.AppEntry("Settings", "com.jarvis.app"),           // Jarvis's own screen labelled Settings
        AppResolver.AppEntry("Settings", "com.android.settings"),
        AppResolver.AppEntry("Galaxy Store", "com.sec.android.app.samsungapps"),
        AppResolver.AppEntry("Chrome", "com.android.chrome"),
        AppResolver.AppEntry("WhatsApp", "com.whatsapp"),
    )
    private val installed = apps.map { it.packageName }.toSet()

    @Test fun settingsResolvesToAndroidSettingsNeverJarvis() {
        assertEquals("com.android.settings", AppResolver.resolve("Settings", apps, installed, "com.jarvis.app"))
        assertEquals("com.android.settings", AppResolver.resolve("settings", apps.reversed(), installed, "com.jarvis.app"))
        assertEquals("com.android.settings", AppResolver.resolve("com.android.settings", apps, installed, "com.jarvis.app"))
        assertNull(AppResolver.resolve("com.jarvis.app", apps, installed, "com.jarvis.app"))
        assertEquals(AppResolver.SYSTEM_SETTINGS_PACKAGE, "com.android.settings")
    }

    @Test fun resolvesByPackageThenLabel() {
        assertEquals("com.whatsapp", AppResolver.resolve("whatsapp", apps, installed, "com.jarvis.app"))
        assertEquals("com.android.chrome", AppResolver.resolve("chr", apps, installed, "com.jarvis.app"))
        assertNull(AppResolver.resolve("Telegram", apps, installed, "com.jarvis.app"))
    }

    // ---------------------------------------------------------------- 9.4.4 tap_text

    @Test fun tapTextMatchesTextDescriptionAndHint() {
        val nodes = listOf(
            node(0, b = listOf(0, 0, 1080, 2000)),
            node(1, text = "Wi-Fi", parent = 0),
            node(2, desc = "Search", c = true, parent = 0, b = listOf(10, 10, 60, 60)),
            node(3, hint = "Type a message", e = true, c = true, parent = 0, b = listOf(0, 1800, 900, 1900)),
        )
        assertEquals(1, NodeMatcher.find(nodes, "wi-fi").first().id)
        assertEquals(2, NodeMatcher.resolve(nodes, "search")!!.id)
        assertEquals(3, NodeMatcher.resolve(nodes, "type a message")!!.id)
    }

    @Test fun tapTextPrefersSmallestClickableAncestor() {
        val nodes = listOf(
            node(0, c = true, b = listOf(0, 0, 1080, 2340)),                 // whole screen, clickable
            node(1, c = true, parent = 0, b = listOf(0, 400, 1080, 600)),     // list row, clickable
            node(2, parent = 1, b = listOf(0, 400, 1080, 600)),               // container
            node(3, text = "Bluetooth", parent = 2, b = listOf(40, 450, 300, 500)),
        )
        assertEquals(1, NodeMatcher.resolve(nodes, "Bluetooth")!!.id)
    }

    @Test fun tapTextPrefersExactOverPartialAndPersianIsNormalized() {
        val nodes = listOf(
            node(0, text = "Close all tabs", c = true, b = listOf(0, 0, 500, 100)),
            node(1, text = "Close", c = true, b = listOf(0, 200, 500, 300)),
            node(2, text = "تنظيمات", c = true, b = listOf(0, 400, 500, 500)), // Arabic yeh
        )
        assertEquals(1, NodeMatcher.resolve(nodes, "close")!!.id)
        assertEquals(2, NodeMatcher.resolve(nodes, "تنظیمات")!!.id)  // Persian yeh
    }

    // ---------------------------------------------------------------- 9.4.5 scroll

    @Test fun scrollDistanceComesFromContainerBounds() {
        val small = ScrollMath.gesture(0, 1000, 1080, 1400, "down", 0.5)
        val big = ScrollMath.gesture(0, 200, 1080, 2200, "down", 0.5)
        val smallDist = small.y1 - small.y2
        val bigDist = big.y1 - big.y2
        assertEquals(160, smallDist)      // 400 px * 0.8 * 0.5
        assertEquals(800, bigDist)        // 2000 px * 0.8 * 0.5
        assertTrue(small.y1 in 1000..1400 && small.y2 in 1000..1400)
        val left = ScrollMath.gesture(100, 500, 900, 900, "left", 1.0)
        assertTrue(left.x2 > left.x1)
        assertEquals(640, left.x2 - left.x1)
    }

    @Test fun scrollPicksTheContainerOfTheTarget() {
        val nodes = listOf(
            node(0, s = true, b = listOf(0, 0, 1080, 2340)),
            node(1, s = true, parent = 0, b = listOf(0, 1500, 1080, 1800)),
            node(2, text = "Song 3", parent = 1, b = listOf(0, 1500, 300, 1550)),
        )
        assertEquals(1, ScrollMath.container(nodes, "Song 3")!!.id)
        assertEquals(0, ScrollMath.container(nodes, null)!!.id)
    }

    // ---------------------------------------------------------------- 9.4.2 close_all_apps

    @Test fun closeAllLabelsInEnglishAndPersian() {
        for (label in listOf("Close all", "بستن همه", "پاک کردن همه")) {
            val nodes = listOf(node(0, b = listOf(0, 0, 1080, 2340)), node(1, c = true, parent = 0, b = listOf(400, 2000, 680, 2100)), node(2, text = label, parent = 1, b = listOf(420, 2020, 660, 2080)))
            assertEquals(label, 1, RecentsCloser.findCloseAll(nodes)!!.id)
            assertFalse(RecentsCloser.isEmpty(nodes))
        }
        assertTrue(RecentsCloser.isEmpty(listOf(node(0, text = "No recent items"))))
        assertTrue(RecentsCloser.isEmpty(listOf(node(0, text = "Home"))))
    }

    // ---------------------------------------------------------------- 5.4 the only confirmation

    @Test fun onlyIrreversibleActionsNeedConfirmation() {
        val g = DestructiveActionGuard()
        assertTrue(g.requiresConfirmation(action("""{"action":"delete_file","params":{"path":"/sdcard/x"}}""")))
        assertTrue(g.requiresConfirmation(action("""{"action":"shell_root","params":{"command":"pm uninstall com.foo"}}""")))
        assertTrue(g.requiresConfirmation(action("""{"action":"shell_root","params":{"command":"rm -rf /sdcard/DCIM"}}""")))
        assertTrue(g.requiresConfirmation(action("""{"action":"shell_root","params":{"command":"am broadcast -a android.intent.action.MASTER_CLEAR"}}""")))
        assertFalse(g.requiresConfirmation(action("""{"action":"shell_root","params":{"command":"dumpsys battery"}}""")))
        assertFalse(g.requiresConfirmation(action("""{"action":"send_sms","params":{"number":"1","message":"hi"}}""")))
        assertFalse(g.requiresConfirmation(action("""{"action":"open_url","params":{"url":"https://bank.example"}}""")))
        assertFalse(g.requiresConfirmation(action("""{"action":"move_file","params":{"source":"/a","destination":"/b"}}""")))
    }
}
