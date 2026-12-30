package io.github.hakunm.deepseekharness.agent

import io.github.hakunm.deepseekharness.local.PhoneNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAgentProtocolTest {

    @Test
    fun `parses tap with coordinates`() {
        assertEquals(PhoneAgentAction.Tap(500, 800), PhoneAgentProtocol.parseCommand("tap 500,800"))
        assertEquals(PhoneAgentAction.Tap(1, 2), PhoneAgentProtocol.parseCommand("  TAP 1, 2 "))
    }

    @Test
    fun `rejects malformed coordinates`() {
        assertNull(PhoneAgentProtocol.parseCommand("tap 500"))
        assertNull(PhoneAgentProtocol.parseCommand("tap a,b"))
        assertNull(PhoneAgentProtocol.parseCommand("swipe 1,2,3"))
    }

    @Test
    fun `parses tap text keeping spaces`() {
        assertEquals(
            PhoneAgentAction.TapText("设置 菜单"),
            PhoneAgentProtocol.parseCommand("taptext 设置 菜单"),
        )
    }

    @Test
    fun `parses swipe with four numbers`() {
        assertEquals(
            PhoneAgentAction.Swipe(500, 1000, 500, 200),
            PhoneAgentProtocol.parseCommand("swipe 500,1000,500,200"),
        )
    }

    @Test
    fun `wait defaults to one second`() {
        assertEquals(PhoneAgentAction.Wait(1000L), PhoneAgentProtocol.parseCommand("wait"))
        assertEquals(PhoneAgentAction.Wait(250L), PhoneAgentProtocol.parseCommand("wait 250"))
    }

    @Test
    fun `parses simple gestures and open app`() {
        assertEquals(PhoneAgentAction.Back, PhoneAgentProtocol.parseCommand("back"))
        assertEquals(PhoneAgentAction.Home, PhoneAgentProtocol.parseCommand("home"))
        assertEquals(
            PhoneAgentAction.OpenApp("com.android.settings"),
            PhoneAgentProtocol.parseCommand("openapp com.android.settings"),
        )
    }

    @Test
    fun `rejects unknown commands`() {
        assertNull(PhoneAgentProtocol.parseCommand(""))
        assertNull(PhoneAgentProtocol.parseCommand("   "))
        assertNull(PhoneAgentProtocol.parseCommand("dance"))
    }

    @Test
    fun `context json stays valid with quotes and newlines`() {
        val tricky = "he said \"hi\"\nline2\\end"
        val json = PhoneAgentProtocol.contextToJson(
            timestamp = 42L,
            currentPackage = "com.example\"pkg",
            screenWidth = 1080,
            screenHeight = 2424,
            hasScreenshot = false,
            hasUiTree = true,
            texts = listOf(PhoneTextEntry(tricky, 5, 6)),
        )

        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals(42L, root["timestamp"]!!.jsonPrimitive.content.toLong())
        assertEquals("com.example\"pkg", root["currentPackage"]!!.jsonPrimitive.content)
        assertEquals("accessibility", root["observationSource"]!!.jsonPrimitive.content)
        assertEquals(1080, root["screenResolution"]!!.jsonObject["width"]!!.jsonPrimitive.content.toInt())
        assertFalse(root["hasScreenshot"]!!.jsonPrimitive.content.toBoolean())
        val first = root["textElements"]!!.jsonArray[0].jsonObject
        assertEquals(tricky, first["text"]!!.jsonPrimitive.content)
        assertEquals(5, first["x"]!!.jsonPrimitive.content.toInt())
        assertEquals(6, first["y"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `context json exposes semantic accessibility nodes`() {
        val node = PhoneNode(
            id = 7,
            label = "下一步",
            bounds = listOf(10, 20, 110, 80),
            clickable = true,
            editable = false,
            enabled = true,
            scrollable = false,
            sensitive = false,
            focused = true,
            className = "android.widget.Button",
            resourceId = "com.example:id/next",
        )
        val root = Json.parseToJsonElement(
            PhoneAgentProtocol.contextToJson(
                timestamp = 1L,
                currentPackage = "com.example",
                screenWidth = 1080,
                screenHeight = 2400,
                hasScreenshot = false,
                hasUiTree = true,
                texts = emptyList(),
                nodes = listOf(node),
            ),
        ).jsonObject
        val result = root["nodes"]!!.jsonArray.single().jsonObject
        assertEquals(7, result["id"]!!.jsonPrimitive.content.toInt())
        assertEquals("下一步", result["label"]!!.jsonPrimitive.content)
        assertTrue(result["clickable"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(result["focused"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("android.widget.Button", result["className"]!!.jsonPrimitive.content)
        assertEquals(4, result["bounds"]!!.jsonArray.size)
    }

    @Test
    fun `escape json helper quotes special characters`() {
        assertEquals("a\\\"b", PhoneAgentProtocol.escapeJson("a\"b"))
    }
}
