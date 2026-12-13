/*
 * Share-link → Xray config conversion, ported from Derafsh's ConfigService
 * (https://github.com/Mehinator/Derafsh, MIT License, (c) Mehinator).
 */

package com.metrolist.music.unblock


import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/** One server from the Derafsh list. */
data class ProxyServer(val link: String) {
    /** Display name: the link's #fragment (usually "🇩🇪 Falkenstein 1"). */
    val name: String by lazy {
        if (link.startsWith("vmess://")) {
            runCatching { XrayConfig.decodeVmess(link).optString("ps") }.getOrNull().orEmpty()
        } else {
            runCatching { URLDecoder.decode(link.substringAfter('#', ""), "UTF-8") }.getOrNull().orEmpty()
        }.trim()
    }
}

object XrayConfig {
    val supportedSchemes = setOf("vless", "vmess", "ss", "trojan", "hysteria2")

    /** Parses a subscription body: plain links, one per line, or the same base64-encoded. */
    fun parseList(text: String): List<ProxyServer> {
        val body =
            if (text.contains("://")) {
                text
            } else {
                runCatching { String(decodeBase64(text.filterNot { it.isWhitespace() })) }.getOrDefault(text)
            }
        return body.lineSequence()
            .map { it.trim() }
            .filter { line -> line.substringBefore("://", "") in supportedSchemes }
            .distinct()
            .map(::ProxyServer)
            .toList()
    }

    /**
     * One Xray config with one local SOCKS inbound per server, each routed to
     * its own outbound — so a single process can test many servers at once.
     * Servers whose link cannot be converted are skipped; the map gives the
     * local port of each server that made it in.
     */
    fun build(servers: List<ProxyServer>, nextPort: () -> Int): Pair<String, Map<ProxyServer, Int>> {
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        val ports = LinkedHashMap<ProxyServer, Int>()
        rules.put(rule("ip", JSONArray(PRIVATE_RANGES), "direct"))
        // QUIC (UDP 443) is blocked so clients fall back to TCP at once;
        // many free servers carry UDP badly.
        rules.put(JSONObject().put("type", "field").put("network", "udp").put("port", "443").put("outboundTag", "block"))
        servers.forEachIndexed { index, server ->
            val outbound = runCatching { outbound(server.link) }.getOrNull() ?: return@forEachIndexed
            val tag = "p$index"
            val port = nextPort()
            outbound.put("tag", tag)
            outbounds.put(outbound)
            inbounds.put(
                JSONObject()
                    .put("tag", "in$index")
                    .put("port", port)
                    .put("listen", "127.0.0.1")
                    .put("protocol", "socks")
                    .put("settings", JSONObject().put("auth", "noauth").put("udp", true))
                    .put(
                        "sniffing",
                        JSONObject().put("enabled", true).put("destOverride", JSONArray(listOf("http", "tls"))).put("routeOnly", true),
                    ),
            )
            rules.put(JSONObject().put("type", "field").put("inboundTag", JSONArray(listOf("in$index"))).put("outboundTag", tag))
            ports[server] = port
        }
        outbounds.put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
        outbounds.put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
        val config =
            JSONObject()
                .put("log", JSONObject().put("loglevel", "warning"))
                .put("dns", JSONObject().put("servers", JSONArray(listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"))).put("queryStrategy", "UseIPv4"))
                .put("inbounds", inbounds)
                .put("outbounds", outbounds)
                .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        return config.toString() to ports
    }

    private fun rule(key: String, value: JSONArray, tag: String) =
        JSONObject().put("type", "field").put(key, value).put("outboundTag", tag)

    private val PRIVATE_RANGES =
        listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8", "169.254.0.0/16", "fc00::/7", "fe80::/10")

    internal fun outbound(link: String): JSONObject {
        val clean = link.substringBefore('#').trim()
        return when (clean.substringBefore("://")) {
            "vless" -> vless(clean)
            "vmess" -> vmess(clean)
            "ss" -> shadowsocks(clean)
            "trojan" -> trojan(clean)
            "hysteria2" -> hysteria2(clean)
            else -> error("unsupported")
        }
    }

    // ---- protocols. Flat settings (address/port in settings): Xray 26.11+
    // no longer reads the nested vnext/servers shape.

    private fun vless(link: String): JSONObject {
        val uri = URI(link)
        val q = query(uri)
        val settings =
            JSONObject()
                .put("address", host(uri))
                .put("port", port(uri))
                .put("id", decode(uri.rawUserInfo.orEmpty()))
                .put("encryption", q["encryption"] ?: "none")
                .put("level", 0)
        q["flow"]?.takeIf { it.isNotEmpty() }?.let { settings.put("flow", it) }
        return JSONObject()
            .put("protocol", "vless")
            .put("settings", settings)
            .put("streamSettings", stream(q, host(uri), "none"))
    }

    private fun vmess(link: String): JSONObject {
        val v = decodeVmess(link)
        val address = v.optString("add").ifEmpty { error("no address") }
        val host = v.optString("host").ifEmpty { address }
        val net = v.optString("net").ifEmpty { "tcp" }
        val path = v.optString("path").ifEmpty { "/" }
        val stream = transport(net, host, path, v.optString("type"), v.optString("path"), null)
        secure(
            stream,
            if (v.optString("tls") == "tls") "tls" else "none",
            v.optString("sni").ifEmpty { host },
            v.optString("fp"), null, null, null, null, null,
            v.optString("alpn"), net,
        )
        return JSONObject()
            .put("protocol", "vmess")
            .put(
                "settings",
                JSONObject()
                    .put("address", address)
                    .put("port", v.optString("port").toIntOrNull() ?: 443)
                    .put("id", v.optString("id"))
                    .put("security", v.optString("scy").ifEmpty { "auto" }),
            ).put("streamSettings", stream)
    }

    private fun shadowsocks(link: String): JSONObject {
        val uri = URI(link)
        val userInfo = decode(uri.rawUserInfo ?: error("legacy ss link"))
        val plain = runCatching { String(decodeBase64(userInfo)) }.getOrNull()?.takeIf { it.contains(':') } ?: userInfo
        return JSONObject()
            .put("protocol", "shadowsocks")
            .put(
                "settings",
                JSONObject()
                    .put("address", host(uri))
                    .put("port", port(uri))
                    .put("method", plain.substringBefore(':'))
                    .put("password", plain.substringAfter(':')),
            )
    }

    private fun trojan(link: String): JSONObject {
        val uri = URI(link)
        return JSONObject()
            .put("protocol", "trojan")
            .put(
                "settings",
                JSONObject().put("address", host(uri)).put("port", port(uri)).put("password", decode(uri.rawUserInfo.orEmpty())),
            ).put("streamSettings", stream(query(uri), host(uri), "tls"))
    }

    private fun hysteria2(link: String): JSONObject {
        val uri = URI(link)
        val q = query(uri)
        val tls = JSONObject().put("serverName", q["sni"] ?: host(uri)).put("alpn", JSONArray(listOf("h3")))
        (q["pcs"] ?: q["pinSHA256"])?.takeIf { it.isNotEmpty() }?.let { tls.put("pinnedPeerCertSha256", it) }
        val stream =
            JSONObject()
                .put("network", "hysteria")
                .put("hysteriaSettings", JSONObject().put("version", 2).put("auth", decode(uri.rawUserInfo.orEmpty())))
                .put("security", "tls")
                .put("tlsSettings", tls)
        if (q["obfs"] == "salamander") {
            stream.put(
                "finalmask",
                JSONObject().put(
                    "udp",
                    JSONArray().put(JSONObject().put("type", "salamander").put("settings", JSONObject().put("password", q["obfs-password"].orEmpty()))),
                ),
            )
        }
        return JSONObject()
            .put("protocol", "hysteria")
            .put("settings", JSONObject().put("version", 2).put("address", host(uri)).put("port", port(uri)))
            .put("streamSettings", stream)
    }

    // ---- transport and security

    private fun stream(q: Map<String, String>, address: String, defaultSecurity: String): JSONObject {
        val host = q["host"] ?: q["sni"] ?: address
        val network = q["type"] ?: "tcp"
        val s = transport(network, host, q["path"] ?: "/", q["headerType"], q["serviceName"], q["mode"])
        secure(s, q["security"] ?: defaultSecurity, q["sni"] ?: host, q["fp"], q["pbk"], q["sid"], q["spx"], q["pcs"], q["vcn"], q["alpn"], network)
        return s
    }

    private fun transport(
        networkIn: String,
        host: String,
        path: String,
        headerType: String?,
        serviceName: String?,
        mode: String?,
    ): JSONObject {
        val network = if (networkIn == "splithttp") "xhttp" else networkIn
        val s = JSONObject().put("network", network)
        when (network) {
            "ws" -> s.put("wsSettings", JSONObject().put("path", path).put("host", host))
            "grpc" -> s.put("grpcSettings", JSONObject().put("serviceName", serviceName.orEmpty()).put("multiMode", mode == "multi"))
            "xhttp" -> s.put("xhttpSettings", JSONObject().put("path", path).put("host", host).put("mode", mode?.ifEmpty { null } ?: "auto"))
            "httpupgrade" -> s.put("httpupgradeSettings", JSONObject().put("path", path).put("host", host))
            "http", "h2" -> {
                s.put("network", "http")
                s.put("httpSettings", JSONObject().put("path", path).put("host", JSONArray(listOf(host))).put("method", "GET"))
            }
            "tcp", "raw" ->
                if (headerType == "http") {
                    val request =
                        JSONObject()
                            .put("version", "1.1")
                            .put("method", "GET")
                            .put("path", JSONArray(listOf(path)))
                            .put("headers", JSONObject().put("Host", JSONArray(listOf(host))).put("User-Agent", JSONArray(listOf("Mozilla/5.0"))))
                    s.put("tcpSettings", JSONObject().put("header", JSONObject().put("type", "http").put("request", request)))
                } else if (!headerType.isNullOrEmpty() && headerType != "none") {
                    s.put("tcpSettings", JSONObject().put("header", JSONObject().put("type", headerType)))
                }
        }
        // Dead connections close fast so playback reconnects; no TCP Fast Open.
        s.put("sockopt", JSONObject().put("tcpKeepAliveIdle", 15).put("tcpKeepAliveInterval", 5))
        return s
    }

    private fun secure(
        s: JSONObject,
        security: String,
        serverName: String,
        fp: String?,
        pbk: String?,
        sid: String?,
        spx: String?,
        pcs: String?,
        vcn: String?,
        alpn: String?,
        network: String?,
    ) {
        s.put("security", security)
        val fingerprint = fp?.ifEmpty { null } ?: "chrome"
        when (security) {
            "tls" -> {
                val tls = JSONObject().put("serverName", serverName).put("fingerprint", fingerprint)
                fixedAlpn(alpn, network == "ws" || network == "httpupgrade")?.let { a ->
                    tls.put("alpn", JSONArray(a.split(',').filter { it.isNotEmpty() }))
                }
                pcs?.takeIf { it.isNotEmpty() }?.let { tls.put("pinnedPeerCertSha256", it) }
                vcn?.takeIf { it.isNotEmpty() }?.let { tls.put("verifyPeerCertByName", it) }
                s.put("tlsSettings", tls)
            }
            "reality" ->
                s.put(
                    "realitySettings",
                    JSONObject()
                        .put("show", false)
                        .put("fingerprint", fingerprint)
                        .put("serverName", serverName)
                        .put("publicKey", pbk.orEmpty())
                        .put("shortId", sid.orEmpty())
                        .put("spiderX", spx.orEmpty()),
                )
        }
    }

    /** ws/httpupgrade speak only HTTP/1.1 after the handshake; anything else breaks behind Cloudflare. */
    private fun fixedAlpn(alpn: String?, isUpgrade: Boolean): String? =
        when {
            alpn.isNullOrBlank() -> null
            isUpgrade -> "http/1.1"
            else -> alpn
        }

    // ---- helpers

    internal fun decodeVmess(link: String): JSONObject =
        JSONObject(String(decodeBase64(link.removePrefix("vmess://").substringBefore('#'))).trimStart('﻿'))

    private fun decodeBase64(s: String): ByteArray {
        val t = s.trim().replace('-', '+').replace('_', '/')
        return java.util.Base64.getDecoder().decode(t.padEnd(t.length + (4 - t.length % 4) % 4, '='))
    }

    private fun query(uri: URI): Map<String, String> =
        uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate { part ->
            decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
        }

    private fun decode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun host(uri: URI): String = (uri.host ?: error("no host")).removePrefix("[").removeSuffix("]")

    private fun port(uri: URI): Int = if (uri.port == -1) 443 else uri.port
}
