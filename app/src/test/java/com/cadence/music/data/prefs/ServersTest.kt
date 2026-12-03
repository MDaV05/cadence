package com.cadence.music.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServersTest {

    @Test
    fun `entry json round-trips all fields`() {
        val e = ServerEntry(
            id = "a1", type = ServerType.JELLYFIN, url = "https://box:8096",
            user = "u", password = null, token = "tok", userId = "uid1", active = true,
        )
        assertEquals(e, ServerEntry.fromJson(e.toJson()))
    }

    @Test
    fun `nulls survive round-trip`() {
        val e = ServerEntry("p", ServerType.SUBSONIC, "http://h", "u", "pw", null, null, false)
        val back = ServerEntry.fromJson(e.toJson())
        assertEquals(null, back.token)
        assertEquals(null, back.userId)
        assertEquals(false, back.active)
    }

    @Test
    fun `type parses strictly`() {
        assertEquals(ServerType.PLEX, ServerType.valueOf("PLEX"))
        assertNull(runCatching { ServerType.valueOf("plex") }.getOrNull())
    }

    @Test
    fun `customName and secondaryUrl round-trip properly`() {
        val e = ServerEntry(
            id = "s1", type = ServerType.SUBSONIC, url = "https://lan:4533",
            user = "alice", password = "secret", customName = "Home Subsonic",
            secondaryUrl = "https://wan.example.com",
        )
        val parsed = ServerEntry.fromJson(e.toJson())
        assertEquals("Home Subsonic", parsed.customName)
        assertEquals("https://wan.example.com", parsed.secondaryUrl)
        assertEquals(e, parsed)
    }

    @Test
    fun `blank customName and secondaryUrl normalize to null`() {
        val json = org.json.JSONObject()
            .put("id", "s2")
            .put("type", "SUBSONIC")
            .put("url", "https://lan:4533")
            .put("user", "bob")
            .put("customName", "  ")
            .put("secondaryUrl", "   ")
        val parsed = ServerEntry.fromJson(json)
        assertNull(parsed.customName)
        assertNull(parsed.secondaryUrl)
        assertEquals(false, parsed.allowInsecureHttpFallback)
    }

    @Test
    fun `json explicit null fields decode to kotlin null`() {
        val json = org.json.JSONObject()
            .put("id", "s2n")
            .put("type", "SUBSONIC")
            .put("url", "https://lan:4533")
            .put("password", org.json.JSONObject.NULL)
            .put("token", org.json.JSONObject.NULL)
            .put("userId", org.json.JSONObject.NULL)
            .put("customName", org.json.JSONObject.NULL)
            .put("secondaryUrl", org.json.JSONObject.NULL)
        val parsed = ServerEntry.fromJson(json)
        assertNull(parsed.password)
        assertNull(parsed.token)
        assertNull(parsed.userId)
        assertNull(parsed.customName)
        assertNull(parsed.secondaryUrl)
    }

    @Test
    fun `allowInsecureHttpFallback round-trips true and defaults false for legacy json`() {
        val legacyJson = org.json.JSONObject()
            .put("id", "s3")
            .put("type", "JELLYFIN")
            .put("url", "https://wan.example.com")
            .put("user", "alice")
        assertEquals(false, ServerEntry.fromJson(legacyJson).allowInsecureHttpFallback)

        val optedIn = ServerEntry(
            id = "s4",
            type = ServerType.JELLYFIN,
            url = "https://wan.example.com",
            user = "alice",
            secondaryUrl = "http://lan.local:8096",
            allowInsecureHttpFallback = true,
        )
        val back = ServerEntry.fromJson(optedIn.toJson())
        assertEquals(true, back.allowInsecureHttpFallback)
        assertEquals(optedIn, back)
    }
}
