package com.metrolist.music.unblock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class XrayConfigTest {
    @Test
    fun vlessRealityLink() {
        val link =
            "vless://11111111-2222-3333-4444-555555555555@example.com:443?encryption=none&security=reality" +
                "&sni=www.google.com&fp=chrome&pbk=KEY&sid=ab&type=tcp&flow=xtls-rprx-vision#%F0%9F%87%A9%F0%9F%87%AA%20Berlin"
        val server = XrayConfig.parseList(link).single()
        assertEquals("🇩🇪 Berlin", server.name)
        val outbound = XrayConfig.outbound(server.link)
        val settings = outbound.getJSONObject("settings")
        assertEquals("example.com", settings.getString("address"))
        assertEquals(443, settings.getInt("port"))
        assertEquals("xtls-rprx-vision", settings.getString("flow"))
        val reality = outbound.getJSONObject("streamSettings").getJSONObject("realitySettings")
        assertEquals("KEY", reality.getString("publicKey"))
        assertEquals("www.google.com", reality.getString("serverName"))
    }

    @Test
    fun oneInboundPerServer() {
        val list =
            "ss://Y2hhY2hhMjAtaWV0Zi1wb2x5MTMwNTpwYXNz@1.2.3.4:8388#a\n" +
                "trojan://secret@host.example:443?type=ws&path=%2Fws&host=cdn.example#b\n" +
                "not a link\n"
        val servers = XrayConfig.parseList(list)
        assertEquals(2, servers.size)
        var port = 20000
        val (json, ports) = XrayConfig.build(servers) { port++ }
        val config = JSONObject(json)
        assertEquals(2, config.getJSONArray("inbounds").length())
        assertEquals(listOf(20000, 20001), ports.values.toList())
        val ss = config.getJSONArray("outbounds").getJSONObject(0).getJSONObject("settings")
        assertEquals("chacha20-ietf-poly1305", ss.getString("method"))
        assertEquals("pass", ss.getString("password"))
    }

    /** Converts the whole bundled Derafsh list; the JSON is checked by the real Xray in CI/dev. */
    @Test
    fun wholeDerafshList() {
        val file = File("build/generated/derafsh/assets/derafsh_servers.txt")
        if (!file.exists()) return
        val servers = XrayConfig.parseList(file.readText())
        var port = 30000
        val (json, ports) = XrayConfig.build(servers) { port++ }
        assertTrue("converted ${ports.size} of ${servers.size}", ports.size >= servers.size * 9 / 10)
        File("build/xray-test-config.json").writeText(json)
    }
}
