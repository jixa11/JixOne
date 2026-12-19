package com.metrolist.music.unblock

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.getSystemService
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.utils.InnerTubeXPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * JixOne "connect without filter": when YouTube cannot be reached directly,
 * run the Xray core in-app on servers from the free Derafsh list
 * (github.com/Mehinator/Derafsh) and route only JixOne's own traffic
 * through it, via a process-wide [ProxySelector].
 *
 * A server is only used once it passed the same requests playback makes:
 * a stream is resolved through it and its first bytes are downloaded.
 * Many servers connect but are refused by YouTube; those are skipped.
 */
object Unblocker {
    enum class Mode { AUTO, ON, OFF }

    sealed interface State {
        /** Not running (mode off, or not started yet). */
        data object Off : State

        /** Checking whether YouTube is reachable without help. */
        data object Checking : State

        /** YouTube works without it (no filter, or the phone's own VPN). */
        data object Direct : State

        data class Searching(val tested: Int, val total: Int) : State

        data class Connected(val server: ProxyServer, val pingMs: Long) : State

        /** No working server found right now. */
        data object Failed : State

        /** This build/device has no Xray core (e.g. x86). */
        data object Unavailable : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state

    /** Xray port of the server in use; 0 = direct. App traffic reaches it through [SocksRelay]. */
    @Volatile
    private var activePort = 0
        set(value) {
            if (field != value) lastSwitch = System.currentTimeMillis()
            val wasProxied = field > 0
            field = value
            SocksRelay.switchTo(value)
            if (wasProxied != (value > 0)) applyWebViewProxy(value > 0)
        }

    @Volatile
    private var lastSwitch = 0L

    private val _serverChanges = MutableStateFlow(0L)

    /** Ticks when the server changes: stream addresses resolved before are tied to the old server's IP. */
    val serverChanges: StateFlow<Long> = _serverChanges

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var xray: XrayProcess? = null
    /** Tested servers of the running core, ready to take over at once. */
    @Volatile
    private var backups: List<Pair<ProxyServer, Int>> = emptyList()

    /** The rest of the batch, still being probed after connecting: each fast one becomes a backup. */
    private var probing: Job? = null
    private lateinit var appContext: Context
    var mode: Mode = Mode.AUTO
        private set

    // Ordinary songs: the famous "dQw4w9WgXcQ" is exempt from YouTube's bot
    // check, so it passed on servers through which nothing else played.
    private val TEST_VIDEO_IDS = listOf("kJQP7kiw5Fk", "60ItHLz5WEA")
    private const val BATCH_SIZE = 120

    /** A YouTube video server (googlevideo), as Derafsh probes it. */
    private const val VIDEO_PROBE = "https://rr1---sn-4g5ednsz.googlevideo.com/generate_204"
    private const val LIST_MAX_AGE_MS = 3 * 60 * 60 * 1000L
    private val MIRRORS =
        listOf(
            "https://cdn.jsdelivr.net/gh/Mehinator/Derafsh@main/derafsh_servers.txt",
            "https://fastly.jsdelivr.net/gh/Mehinator/Derafsh@main/derafsh_servers.txt",
            "https://gcore.jsdelivr.net/gh/Mehinator/Derafsh@main/derafsh_servers.txt",
            "https://testingcf.jsdelivr.net/gh/Mehinator/Derafsh@main/derafsh_servers.txt",
            "https://raw.githubusercontent.com/Mehinator/Derafsh/main/derafsh_servers.txt",
        )

    private val directClient =
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()

    private fun clientVia(port: Int, timeoutSec: Long = 8) =
        directClient.newBuilder()
            .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()

    /** Call once from Application.onCreate. */
    fun install(context: Context, mode: Mode) {
        appContext = context.applicationContext
        // Unit tests (Robolectric) share one JVM: a process-wide selector
        // would outlive the test sandbox and break later downloads.
        if (android.os.Build.FINGERPRINT == "robolectric") return
        val fallback = ProxySelector.getDefault()
        ProxySelector.setDefault(
            object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> {
                    val port = activePort
                    val host = uri?.host.orEmpty()
                    return if (port > 0 && host != "127.0.0.1" && host != "localhost") {
                        listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", SocksRelay.port)))
                    } else {
                        runCatching { fallback?.select(uri) }.getOrNull() ?: listOf(Proxy.NO_PROXY)
                    }
                }

                override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                    fallback?.connectFailed(uri, sa, ioe)
                }
            },
        )
        setMode(mode)
        watchNetwork()
    }

    fun setMode(newMode: Mode) {
        mode = newMode
        restart()
    }

    /** Finds another server (the "try another" button, or after failures). */
    fun restart(skipCurrent: Boolean = false) {
        val current = (_state.value as? State.Connected)?.server
        job?.cancel()
        job =
            scope.launch {
                stopCore()
                Diag.log("restart mode=$mode skipCurrent=$skipCurrent")
                when {
                    mode == Mode.OFF -> _state.value = State.Off
                    !XrayProcess.isAvailable(appContext) -> {
                        _state.value = if (mode == Mode.AUTO && directWorks()) State.Direct else State.Unavailable
                    }
                    mode == Mode.AUTO && run {
                        _state.value = State.Checking
                        directPlays()
                    } -> {
                        Diag.log("own connection plays -> Direct")
                        _state.value = State.Direct
                    }
                    else -> {
                        connect(exclude = setOfNotNull(current?.takeIf { skipCurrent }))
                        watchHealth()
                    }
                }
            }
    }

    private fun stopCore() {
        probing?.cancel()
        probing = null
        activePort = 0
        xray?.stop()
        xray = null
        backups = emptyList()
    }

    /**
     * Does music really play on the user's own connection — their own
     * internet, or their own VPN if one is on? Same test as for a server:
     * a real stream must download. Only if not do we connect a server; our
     * Xray then runs on top of whatever the phone uses (the user's VPN stays
     * connected) and carries only JixOne's traffic.
     */
    private suspend fun directPlays(): Boolean = directWorks() && playsThrough(0)

    @Volatile
    private var failingOver = false

    /** Servers that connected but did not play a song this session. */
    private val badServers = java.util.Collections.synchronizedSet(mutableSetOf<ProxyServer>())

    /**
     * YouTube's PO token is made in a WebView, which ignores the app's Java
     * proxy settings: point it at the relay too, so it is not filtered.
     */
    private fun applyWebViewProxy(on: Boolean) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
                    Diag.log("webview proxy: not supported")
                    return@runCatching
                }
                val controller = androidx.webkit.ProxyController.getInstance()
                val executor = java.util.concurrent.Executor { it.run() }
                if (on) {
                    // Chromium spells SOCKS5 "socks5://"; older WebViews may only take "socks://".
                    val applied =
                        listOf("socks5", "socks").firstOrNull { scheme ->
                            runCatching {
                                val config =
                                    androidx.webkit.ProxyConfig.Builder()
                                        .addProxyRule("$scheme://127.0.0.1:${SocksRelay.port}")
                                        .addBypassRule("127.0.0.1")
                                        .build()
                                controller.setProxyOverride(config, executor) { Diag.log("webview proxy: on ($scheme)") }
                            }.onFailure { Diag.log("webview proxy $scheme: ${Diag.describe(it)}") }.isSuccess
                        }
                    if (applied == null) Diag.log("webview proxy: none accepted")
                } else {
                    controller.clearProxyOverride(executor) { Diag.log("webview proxy: off") }
                }
            }.onFailure { Diag.log("webview proxy failed: ${Diag.describe(it)}") }
        }
    }

    /** Marks [server] as the one in use and tells the player to retry with it. */
    private fun announce(server: ProxyServer, pingMs: Long) {
        Diag.log("CONNECTED ${server.name.trim()} port=$activePort")
        _state.value = State.Connected(server, pingMs)
        _serverChanges.value = _serverChanges.value + 1
    }

    /**
     * A song failed. On the user's own connection: check it again. On a
     * server: it connected but does not play, so drop it and move to the
     * next one; the player retries the song on each new server, so this
     * repeats until a server plays it (or none is left).
     */
    fun onPlaybackFailed() {
        when (val state = _state.value) {
            is State.Direct -> if (mode == Mode.AUTO) restart()
            is State.Connected -> {
                // Errors right after a switch are the connections we cut, not the server.
                if (failingOver || System.currentTimeMillis() - lastSwitch < 3_000) {
                    Diag.log("playback failed (ignored: switching)")
                    return
                }
                Diag.log("playback failed on ${state.server.name.trim()} -> next server")
                failingOver = true
                badServers += state.server
                forgetGood(state.server)
                val current = job
                job =
                    scope.launch {
                        try {
                            current?.cancel()
                            failOver()
                        } finally {
                            failingOver = false
                        }
                        if (_state.value is State.Connected) watchHealth()
                    }
            }
            else -> Unit
        }
    }

    private fun directWorks(): Boolean =
        runCatching {
            // A working connection or VPN answers in well under a second; behind the
            // filter this hangs, and every second here delays the search.
            directClient.newBuilder().callTimeout(2_500, TimeUnit.MILLISECONDS).build()
                .newCall(Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().use { it.code == 204 }
        }.getOrDefault(false)

    private suspend fun connect(exclude: Set<ProxyServer>) {
        val known = loadGood()
        val list = loadServers()
        // Derafsh's list is already ordered by what works inside Iran; on top,
        // the community reports say which servers worked (or kept failing)
        // for other users on this same internet (ISP).
        val (goodKeys, badKeys) = networkHints()
        val byKey = list.associateBy { keyOf(it) }
        val communityGood = goodKeys.mapNotNull { byKey[it] }
        val candidates =
            (known + communityGood + list).distinct()
                .filterNot { it in exclude || it in badServers || keyOf(it) in badKeys || (it !in known && it.link in recentFailures()) }
        if (candidates.isEmpty()) {
            _state.value = State.Failed
            return
        }
        Diag.log(
            "search: ${candidates.size} candidates (${known.size} worked here before, ${communityGood.size} worked for others on " +
                "$networkKey, ${badKeys.size} reported bad, ${badServers.size} failed this session)",
        )
        var tested = 0
        _state.value = State.Searching(0, candidates.size)
        // Servers that played here before get a round of their own first: in a
        // crowd of 120 on slow mobile data they can miss the probe window.
        val (mine, rest) = candidates.partition { it in known }
        val batches = listOf(mine).filter { it.isNotEmpty() } + rest.chunked(BATCH_SIZE)
        for (batch in batches) {
            if (!currentCoroutineContext().isActive) return
            if (tryBatch(batch)) {
                // Refresh the list through the working server for next time.
                refreshListVia(activePort)
                return
            }
            tested += batch.size
            _state.value = State.Searching(tested, candidates.size)
        }
        stopCore()
        _state.value = State.Failed
    }

    /** Starts one Xray with every server of [batch] on its own port and keeps the first that really plays. */
    private suspend fun tryBatch(batch: List<ProxyServer>): Boolean {
        stopCore()
        val (config, ports) = XrayConfig.build(batch) { freePort() }
        if (ports.isEmpty()) return false
        val process = XrayProcess.start(appContext, config, ports.values.first()) ?: return false
        xray = process

        // Pipelined like Derafsh: every server is probed at once with short
        // timeouts, and the first one fast enough goes to the song test right
        // away instead of waiting for the slowest of the batch.
        val fast = kotlinx.coroutines.channels.Channel<Triple<ProxyServer, Int, Long>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val probeJob = SupervisorJob()
        val probes = CoroutineScope(Dispatchers.IO + probeJob)
        val gate = Semaphore(48)
        val jobs =
            ports.entries.map { (server, port) ->
                probes.launch {
                    gate.withPermit {
                        val start = System.nanoTime()
                        // YouTube's video servers themselves: many free servers open
                        // youtube.com but block googlevideo, where the audio comes from.
                        // Xray may still be opening its ports: a quick refusal gets one retry.
                        val ok = answers(port, 5) || (System.nanoTime() - start < 2_000_000_000L && run { delay(1_500); answers(port, 5) })
                        if (!ok) return@withPermit
                        val ping = (System.nanoTime() - start) / 1_000_000
                        // Many free servers answer small requests but stall on real downloads.
                        val bytes = bulkBytes(port)
                        Diag.log("  ${server.name.trim()}: ${ping}ms, ${bytes / 1024} KB")
                        if (bytes >= 150_000) fast.send(Triple(server, port, ping))
                    }
                }
            }
        probes.launch { jobs.forEach { it.join() }; fast.close() }
        var tried = 0
        val known = loadGood().toSet()
        val waiting = mutableListOf<Triple<ProxyServer, Int, Long>>()
        while (tried < 4) {
            // Gather what arrives in ~1 s, then try servers that played here before first.
            if (waiting.isEmpty()) waiting += fast.receiveCatching().getOrNull() ?: break
            withTimeoutOrNull(1_000) { while (true) waiting += fast.receiveCatching().getOrNull() ?: break }
            val entry = waiting.minWith(compareBy({ it.first !in known }, { it.third }))
            waiting -= entry
            tried++
            val (server, port, ping) = entry
            val coldStart = !warm
            if (!playsThrough(port)) {
                if (!coldStart) rememberFailure(server)
                continue
            }
            run {
                activePort = port
                // The rest of the batch keeps being probed: every fast server joins the backups.
                backups = (waiting + generateSequence { fast.tryReceive().getOrNull() }).map { it.first to it.second }
                probing = probeJob
                probes.launch {
                    for (more in fast) {
                        backups = backups + (more.first to more.second)
                        Diag.log("backup added: ${more.first.name.trim()} (${backups.size} ready)")
                    }
                }
                saveGood(server)
                announce(server, ping)
                // The one-time PO token and player setup, before the user presses play.
                scope.launch { runCatching { InnerTubeXPlayer.prewarm() } }
                return true
            }
        }
        probeJob.cancel()
        Diag.log("batch ${batch.size}: tried $tried, none played")
        process.stop()
        xray = null
        return false
    }

    /**
     * Has a song test finished in this process? The first one also sets up the
     * PO token (WebView) and downloads and compiles YouTube's player, which on
     * slow mobile data took over 18 s and failed good servers.
     */
    @Volatile
    private var warm = false

    private suspend fun playsThrough(port: Int): Boolean {
        val previous = activePort
        activePort = port
        val ok =
            // A server YouTube serves resolves in under 10 s; through refused ones the
            // extractor tries client after client for 30 s, so stop well before.
            withTimeoutOrNull(if (warm) 18_000L else 35_000L) {
                InnerTubeXPlayer.clearStreamClientFailures()
                // First start behind the filter: the visitor id YouTube needs
                // could not be fetched yet; get it through this server.
                if (com.metrolist.innertube.YouTube.visitorData == null) {
                    com.metrolist.innertube.YouTube.visitorData().getOrNull()?.let { com.metrolist.innertube.YouTube.visitorData = it }
                }
                val cm = appContext.getSystemService<ConnectivityManager>() ?: return@withTimeoutOrNull false
                // A song can be blocked in the server's country: then try another.
                val data =
                    TEST_VIDEO_IDS.firstNotNullOfOrNull { id ->
                        InnerTubeXPlayer.playerResponseForPlayback(
                            videoId = id,
                            audioQuality = AudioQuality.AUTO,
                            connectivityManager = cm,
                            // Needs no PO token or player script, so the test is not
                            // held up by the one-time setup (that took ~25 s cold).
                            contentHints = com.metrolist.innertubex.extraction.ContentHints(playbackClientOverrideId = "IOS_PRODUCER"),
                        ).onFailure { Diag.log("  port $port resolve $id failed: ${Diag.describe(it)}") }
                            .getOrNull()
                    } ?: return@withTimeoutOrNull false
                Diag.log(
                    "  port $port resolved: client=${data.streamClient} itag=${data.format.itag} len=${data.format.contentLength} " +
                        "bounded=${data.requireBoundedRange} chunk=${data.rangeChunkSizeBytes} host=${runCatching { java.net.URI(data.streamUrl).host }.getOrNull()}",
                )
                val client =
                    if (port == 0) {
                        directClient.newBuilder().proxy(null).proxySelector(ProxySelector.getDefault())
                            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
                            .callTimeout(25, TimeUnit.SECONDS).build()
                    } else {
                        clientVia(port, 25).newBuilder().readTimeout(8, TimeUnit.SECONDS).build()
                    }
                // "Connected" must mean "it keeps playing", not just "it
                // starts": YouTube can serve the first seconds and then
                // refuse the rest. So fetch the start, then a piece well
                // past it (where a seek or the rest of the song would be).
                val length = data.format.contentLength ?: 0L
                // Many free servers stop for good after a few hundred KB
                // (Derafsh measured ~365 KB on phones in Iran): a song then
                // starts and dies. So pull 700 KB in one go (500 KB must
                // arrive), then a piece from the middle (a seek).
                val pieces =
                    buildList {
                        val first = if (length > 0) minOf(720_000L, length).toInt() else 720_000
                        add(Triple(0L, first, minOf(500_000, first * 7 / 10)))
                        if (length > 2_000_000) add(Triple(length / 2, 131_072, 65_536))
                    }
                pieces.all { (from, size, need) ->
                    val request =
                        Request.Builder().url(data.streamUrl).apply {
                            data.streamHeaders.forEach { (k, v) -> header(k, v) }
                            header("Range", "bytes=$from-${from + size - 1}")
                        }.build()
                    val started = System.currentTimeMillis()
                    runCatching {
                        client.newCall(request).execute().use { r ->
                            if (!r.isSuccessful) {
                                Diag.log("  port $port range $from: HTTP ${r.code}")
                                return@use false
                            }
                            // Read at most [size] even if the server ignores the range.
                            val input = r.body?.byteStream() ?: return@use false
                            val buffer = ByteArray(16 * 1024)
                            var read = 0
                            while (read < size) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                read += n
                            }
                            Diag.log("  port $port range $from: HTTP ${r.code} ${read}B in ${System.currentTimeMillis() - started}ms")
                            read >= need
                        }
                    }.onFailure { Diag.log("  port $port range $from failed: ${Diag.describe(it)}") }
                        .getOrDefault(false)
                }
            } ?: false.also { Diag.log("  port $port: timed out") }
        Diag.log("  port $port plays=$ok")
        warm = true
        if (!ok) activePort = previous
        return ok
    }

    /** Moves to the next backup that really plays; searches again if none does. */
    private suspend fun failOver() {
        // Backups were tested when found: a quick look that one still answers
        // is enough to switch within seconds (a full song test took ~10 s each).
        val next = backups.firstOrNull { (server, p) -> server !in badServers && answers(p) }
        if (next != null) {
            backups = backups.filter { it != next && it.first !in badServers }
            Diag.log("fail-over to ${next.first.name.trim()} (${backups.size} backups left)")
            activePort = next.second
            saveGood(next.first)
            announce(next.first, 0)
        } else {
            connect(exclude = badServers.toSet() + setOfNotNull((_state.value as? State.Connected)?.server))
        }
    }

    /** Does googlevideo answer through [port] within [timeoutSec]? */
    private fun answers(port: Int, timeoutSec: Long = 4): Boolean =
        runCatching {
            clientVia(port, timeoutSec).newCall(Request.Builder().url(VIDEO_PROBE).build()).execute().use { it.code == 204 }
        }.getOrDefault(false)

    /** While connected: if the server stops answering, move to a backup, else search again. */
    private suspend fun watchHealth() {
        var failures = 0
        var videoFails = 0
        var rounds = 0
        while (currentCoroutineContext().isActive && _state.value is State.Connected) {
            delay(10_000)
            rounds++
            val port = activePort.takeIf { it > 0 } ?: return
            // Every 10 s: does googlevideo answer? Every 2 min: does a real
            // 600 KB download get through? (Servers that answer small
            // requests but stall big downloads look alive and play nothing.)
            val ok = answers(port)
            failures = if (ok) 0 else failures + 1
            // Every minute: drop backups that died, so a fail-over never lands on one.
            if (rounds % 6 == 0) {
                val alive = coroutineScopeAsync(backups) { it.takeIf { (_, p) -> answers(p) } }.filterNotNull()
                if (alive.size != backups.size) Diag.log("health: ${backups.size - alive.size} backups died, ${alive.size} ready")
                backups = alive
            }
            if (ok && rounds % 12 == 1) {
                val bulk = bulkBytes(port)
                Diag.log("health: ${bulk / 1024} KB of 600 KB in 10 s")
                videoFails = if (bulk >= 100_000) 0 else videoFails + 1
            }
            if (failures >= 2 || videoFails >= 2) {
                Diag.log("health: server stopped working (ping fails=$failures, download fails=$videoFails) -> next")
                failures = 0
                videoFails = 0
                badServers += (_state.value as? State.Connected)?.server ?: continue
                failOver()
            }
        }
    }

    /** Bytes of a 600 KB download through [port] within 10 s (a second host if the first gives nothing). */
    private fun bulkBytes(port: Int): Long =
        bulkBytes(port, "https://speed.cloudflare.com/__down?bytes=600000").takeIf { it > 0 }
            ?: bulkBytes(port, "https://cdn.jsdelivr.net/npm/three@0.160.0/build/three.module.js")

    private fun bulkBytes(port: Int, url: String): Long {
        var total = 0L
        runCatching {
            clientVia(port, 10).newBuilder().readTimeout(8, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val input = r.body?.byteStream() ?: return@use
                    val buffer = ByteArray(16 * 1024)
                    while (total < 600_000) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                    }
                }
        }
        return total
    }

    private fun watchNetwork() {
        val cm = appContext.getSystemService<ConnectivityManager>() ?: return
        var first = true
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (first) {
                            first = false
                            return
                        }
                        if (mode != Mode.OFF) scope.launch {
                            delay(2_000)
                            restart()
                        }
                    }
                },
            )
        }
    }

    // ---- server list

    private val dir get() = File(appContext.filesDir, "unblock").apply { mkdirs() }

    private fun loadServers(): List<ProxyServer> {
        val cache = File(dir, "servers.txt")
        if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > LIST_MAX_AGE_MS) {
            fetchList(directClient)?.let { cache.writeText(it) }
        }
        val text =
            cache.takeIf { it.exists() }?.readText()
                ?: runCatching { appContext.assets.open("derafsh_servers.txt").bufferedReader().readText() }.getOrNull()
                ?: return emptyList()
        return XrayConfig.parseList(text)
    }

    private fun refreshListVia(port: Int) {
        val cache = File(dir, "servers.txt")
        if (cache.exists() && System.currentTimeMillis() - cache.lastModified() < LIST_MAX_AGE_MS) return
        scope.launch { fetchList(clientVia(port, 20))?.let { cache.writeText(it) } }
    }

    private fun fetchList(client: OkHttpClient): String? =
        MIRRORS.firstNotNullOfOrNull { url ->
            runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    r.body?.string()?.takeIf { r.isSuccessful && it.contains("://") }
                }
            }.getOrNull()
        }

    /** Servers that worked before, newest first: they are tried first next time. */
    /** Servers that failed the song test in the last 6 h: YouTube refuses them, skip them for a while. */
    private fun recentFailures(): Set<String> {
        val cutoff = System.currentTimeMillis() - 6 * 60 * 60 * 1000L
        return File(dir, "failed.txt").takeIf { it.exists() }?.readLines().orEmpty()
            .mapNotNull { line -> line.split(' ', limit = 2).takeIf { it.size == 2 && (it[0].toLongOrNull() ?: 0) > cutoff }?.get(1) }
            .toSet()
    }

    private fun rememberFailure(server: ProxyServer) {
        runCatching {
            val cutoff = System.currentTimeMillis() - 6 * 60 * 60 * 1000L
            val kept = File(dir, "failed.txt").takeIf { it.exists() }?.readLines().orEmpty()
                .filter { (it.substringBefore(' ').toLongOrNull() ?: 0) > cutoff }.takeLast(300)
            File(dir, "failed.txt").writeText((kept + "${System.currentTimeMillis()} ${server.link}").joinToString("\n"))
        }
    }

    private fun loadGood(): List<ProxyServer> =
        File(dir, "good.txt").takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.map(::ProxyServer).orEmpty()

    private fun forgetGood(server: ProxyServer) {
        runCatching {
            File(dir, "good.txt").writeText(loadGood().filter { it != server }.joinToString("\n") { it.link })
        }
    }

    private fun saveGood(server: ProxyServer) {
        val list = (listOf(server) + loadGood()).distinct().take(10)
        File(dir, "good.txt").writeText(list.joinToString("\n") { it.link })
    }

    /** The internet (ISP) the phone is on, e.g. "AS44244" (Irancell); "unknown" if not found. */
    @Volatile
    private var networkKey = "unknown"

    /** Derafsh's key of a server: sha1 of the link up to "#", 16 hex digits (NetworkHistory.KeyOf). */
    private fun keyOf(server: ProxyServer): String {
        val body = server.link.substringBefore('#').trim()
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(body.toByteArray())
        return digest.joinToString("") { "%02X".format(it) }.take(16)
    }

    /**
     * Which servers worked (good, best first) and which kept failing (bad)
     * for other Derafsh users on this same ISP (derafsh_networks.json, MIT).
     */
    private fun networkHints(): Pair<List<String>, Set<String>> {
        detectNetwork()
        val cache = File(dir, "networks.json")
        if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > LIST_MAX_AGE_MS) {
            MIRRORS.firstNotNullOfOrNull { url ->
                runCatching {
                    directClient.newCall(Request.Builder().url(url.replace("derafsh_servers.txt", "derafsh_networks.json")).build())
                        .execute().use { r -> r.body?.string()?.takeIf { r.isSuccessful && it.startsWith("{") } }
                }.getOrNull()
            }?.let { cache.writeText(it) }
        }
        return runCatching {
            val text =
                cache.takeIf { it.exists() }?.readText()
                    ?: appContext.assets.open("derafsh_networks.json").bufferedReader().readText()
            val net = org.json.JSONObject(text).optJSONObject(networkKey) ?: return@runCatching emptyList<String>() to emptySet()
            val good = net.optJSONArray("good")
            val bad = net.optJSONArray("bad")
            List(good?.length() ?: 0) { good!!.getString(it) } to (0 until (bad?.length() ?: 0)).map { bad!!.getString(it) }.toSet()
        }.getOrDefault(emptyList<String>() to emptySet())
    }

    /** Looks up the ISP directly (not through a server), like Derafsh: ipwho.is, then api.ip.sb. */
    private fun detectNetwork() {
        // Short limits: this runs before the search starts (it took 6 s on mobile data);
        // if both miss, the last known ISP is used.
        val quick = directClient.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()
        val asn =
            runCatching {
                quick.newCall(Request.Builder().url("https://ipwho.is/?fields=connection").build()).execute().use { r ->
                    org.json.JSONObject(r.body!!.string()).optJSONObject("connection")?.optLong("asn") ?: 0L
                }
            }.getOrDefault(0L).takeIf { it > 0 }
                ?: runCatching {
                    quick.newCall(Request.Builder().url("https://api.ip.sb/geoip").build()).execute().use { r ->
                        org.json.JSONObject(r.body!!.string()).optLong("asn")
                    }
                }.getOrDefault(0L)
        val prefs = appContext.getSharedPreferences("unblock", Context.MODE_PRIVATE)
        networkKey =
            if (asn > 0) {
                "AS$asn".also { prefs.edit().putString("network", it).apply() }
            } else {
                prefs.getString("network", "unknown") ?: "unknown"
            }
        Diag.log("network: $networkKey")
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private suspend fun <T, R> coroutineScopeAsync(items: List<T>, block: suspend (T) -> R): List<R> =
        kotlinx.coroutines.coroutineScope { items.map { async { block(it) } }.awaitAll() }
}
