package com.jarvis.core.action

import com.jarvis.core.fakes.TestSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ActionValidatorTest {

    private val v = TestSchema.validator

    /** Every action of spec 9.3, written out from the spec. */
    private val spec93 = listOf(
        "open_app", "open_url", "open_profile", "list_apps", "back", "home", "recents", "close_all_apps", "open_notifications", "open_quick_settings",
        "read_screen", "screenshot", "tap_text", "tap_xy", "long_press_text", "long_press_xy", "scroll", "swipe", "type_text", "press_key", "submit", "clear_text", "wait",
        "get_device_state", "get_battery", "set_setting", "set_ringtone", "toggle", "set_alarm", "set_timer", "add_calendar_event", "copy_to_clipboard", "share_text", "open_settings_page",
        "call", "send_sms", "send_whatsapp", "whatsapp_call", "send_email", "open_contact",
        "media_control", "record_audio", "download_file", "download_audio", "install_apk", "list_files", "move_file", "copy_file", "rename_file", "delete_file", "create_folder",
        "instagram_post", "instagram_dm", "x_search", "x_post",
        "ask_user", "pause_for_user", "speak", "notify", "finish",
        "shell_root",
    )

    private fun rejects(json: String): List<String> = try {
        v.parse(json); fail("expected rejection: $json"); emptyList()
    } catch (e: InvalidActionException) {
        e.errors
    }

    @Test fun schemaContainsExactlyTheSpecActions() {
        assertEquals(61, spec93.size)
        assertEquals(spec93.toSet(), TestSchema.schema.actionNames.toSet())
        assertEquals(spec93.toSet(), ActionType.entries.map { it.wireName }.toSet())
    }

    @Test fun passiveActionsAreExactlyTheSpecList() {
        val spec = setOf("read_screen", "screenshot", "wait", "get_device_state", "get_battery", "list_apps", "list_files", "speak", "notify", "ask_user", "pause_for_user", "finish", "copy_to_clipboard")
        assertEquals(spec, ActionType.entries.filter { it.passive }.map { it.wireName }.toSet())
    }

    @Test fun validActionParses() {
        val a = v.parse("""{"action":"open_app","params":{"app":"com.android.settings"},"final":true,"expect":"Settings opens"}""")
        assertEquals(ActionType.OPEN_APP, a.type)
        assertEquals("com.android.settings", a.str("app"))
        assertTrue(a.final)
    }

    @Test fun unknownActionIsRejected() {
        assertTrue(rejects("""{"action":"launch_rockets","params":{}}""").isNotEmpty())
    }

    @Test fun missingRequiredParamIsRejected() {
        assertTrue(rejects("""{"action":"tap_xy","params":{"x":10}}""").any { it.contains("missing required 'y'") })
    }

    @Test fun wrongTypeIsRejectedNotCoerced() {
        assertTrue(rejects("""{"action":"tap_xy","params":{"x":"10","y":20}}""").any { it.contains("expected integer") })
        assertTrue(rejects("""{"action":"tap_xy","params":{"x":10.5,"y":20}}""").any { it.contains("expected integer") })
    }

    @Test fun extraPropertyIsRejected() {
        assertTrue(rejects("""{"action":"back","params":{"times":3}}""").any { it.contains("unexpected property 'times'") })
        assertTrue(rejects("""{"action":"back","params":{},"batch":[1,2]}""").any { it.contains("unexpected property 'batch'") })
    }

    @Test fun enumAndRangeAreEnforced() {
        assertTrue(rejects("""{"action":"scroll","params":{"direction":"sideways"}}""").any { it.contains("must be one of") })
        assertTrue(rejects("""{"action":"set_alarm","params":{"hour":25,"minute":0}}""").any { it.contains("above maximum") })
    }

    @Test fun malformedJsonIsRejected() {
        assertTrue(rejects("""{"action":"back","params":{""").any { it.contains("not valid JSON") })
    }

    @Test fun callNeedsNumberOrContact() {
        assertTrue(rejects("""{"action":"call","params":{}}""").any { it.contains("at least 1") })
        assertEquals("+98912", v.parse("""{"action":"call","params":{"number":"+98912"}}""").str("number"))
    }

    @Test fun functionCallPathUsesSameValidator() {
        val a = v.fromFunctionCall("shell_root", """{"params":{"command":"id"}}""", "call-1")
        assertEquals(ActionType.SHELL_ROOT, a.type)
        assertEquals("call-1", a.callId)
        try {
            v.fromFunctionCall("shell_root", """{"params":{}}""")
            fail()
        } catch (e: InvalidActionException) {
            assertEquals("shell_root", e.rawName)
        }
    }

    @Test fun errorReportIsStructured() {
        val e = try { v.parse("""{"action":"tap_xy","params":{}}"""); null } catch (e: InvalidActionException) { e }!!
        val r: JsonObject = v.errorReport(e)
        assertEquals("schema_validation_failed", r["error"]!!.jsonPrimitive.content)
        assertTrue((r["details"] as JsonArray).size >= 2)
    }

    @Test fun everyActionHasAToolDefinitionForBothWireFormats() {
        assertEquals(61, TestSchema.schema.chatCompletionsTools().size)
        assertEquals(61, TestSchema.schema.geminiFunctionDeclarations().size)
        val geminiText = TestSchema.schema.geminiFunctionDeclarations().toString()
        assertFalse(geminiText.contains("additionalProperties"))
    }

    @Test fun systemPromptReferencesEveryAction() {
        val prompt = TestSchema.systemPrompt()
        spec93.forEach { assertTrue("system prompt misses $it", prompt.contains(it)) }
        assertTrue(prompt.contains("\"بسه\"") && prompt.contains("\"stop\""))
    }
}
