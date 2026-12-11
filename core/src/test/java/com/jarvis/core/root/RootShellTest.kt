package com.jarvis.core.root

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RootShellTest {
    @Test fun commandsGoThroughSuDashC() {
        assertEquals("su -c", RootShell.SU_COMMAND)
        assertEquals("'it'\\''s'", RootShell.q("it's"))
    }

    /** On a machine without su (this build host), root is reported unavailable, never faked. */
    @Test fun unavailableRootIsReportedHonestlyAndLogged() = runTest {
        val log = File.createTempFile("root", ".log")
        val shell = RootShell(log)
        val r = shell.run("id")
        if (shell.isAvailable == false) {
            assertFalse(r.ok)
            assertEquals(-1, r.exitCode)
            assertTrue(r.stderr.contains("root unavailable"))
            assertTrue(log.readText().contains("-> exit -1"))
            println("ROOT_PROBE available=false stderr=${r.stderr}")
        } else {
            assertTrue(r.ok)
        }
    }
}
