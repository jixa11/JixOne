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
    private var backups: List<Pair<ProxyServer, Int>> = emptyList()
    private lateinit var appContext: Context
    var mode: Mode = Mode.AUTO
        private set

    private const val TEST_VIDEO_ID = "dQw4w9WgXcQ"
    private const val BATCH_SIZE = 40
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
            directClient.newCall(Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().use { it.code == 204 }
        }.getOrDefault(false)

    private suspend fun connect(exclude: Set<ProxyServer>) {
        val known = loadGood()
        val list = loadServers()
        val candidates =
            (known + list.sortedBy { regionRank(it.name) }).distinct().filterNot { it in exclude || it in badServers }
        if (candidates.isEmpty()) {
            _state.value = State.Failed
            return
        }
        Diag.log("search: ${candidates.size} candidates (${known.size} known good, ${badServers.size} bad skipped)")
        var tested = 0
        _state.value = State.Searching(0, candidates.size)
        for (batch in candidates.chunked(BATCH_SIZE)) {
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
    /**
     * YouTube Music is fully available, and plays most reliably, from the
     * US; then other big YouTube Music markets. Names carry a flag emoji.
     */
    private fun regionRank(name: String): Int {
        val order = listOf("🇺🇸", "🇨🇦", "🇬🇧", "🇩🇪", "🇳🇱", "🇫🇷", "🇸🇪", "🇫🇮", "🇯🇵", "🇸🇬")
        val i = order.indexOfFirst { name.contains(it) }
        return if (i >= 0) i else order.size
    }

    private suspend fun tryBatch(batch: List<ProxyServer>): Boolean {
        stopCore()
        val (config, ports) = XrayConfig.build(batch) { freePort() }
        if (ports.isEmpty()) return false
        val process = XrayProcess.start(appContext, config, ports.values.first()) ?: return false
        xray = process

        // 1. Does it connect at all, and how fast?
        val gate = Semaphore(20)
        val alive =
            coroutineScopeAsync(ports.entries.toList()) { (server, port) ->
                gate.withPermit {
                    val start = System.nanoTime()
                    val ok =
                        runCatching {
                            clientVia(port).newCall(Request.Builder().url("https://www.youtube.com/generate_204").build())
                                .execute().use { it.code == 204 }
                        }.getOrDefault(false)
                    if (ok) Triple(server, port, (System.nanoTime() - start) / 1_000_000) else null
                }
            }.filterNotNull().sortedBy { it.third }

        // 2. The request test: does YouTube actually let us play through it?
        // Region first (US plays best), then speed; a few per batch keeps the search short.
        val ranked = alive.sortedWith(compareBy({ regionRank(it.first.name) }, { it.third }))
        Diag.log("batch ${batch.size}: ${alive.size} answer; trying ${ranked.take(5).joinToString { "${it.first.name.trim()} ${it.third}ms" }}")
        for ((index, entry) in ranked.take(5).withIndex()) {
            val (server, port, ping) = entry
            if (playsThrough(port)) {
                activePort = port
                backups = ranked.drop(index + 1).map { it.first to it.second }
                saveGood(server)
                announce(server, ping)
                return true
            }
        }
        process.stop()
        xray = null
        return false
    }

    private suspend fun playsThrough(port: Int): Boolean {
        val previous = activePort
        activePort = port
        val ok =
            // Generous: resolving through a slow free server (and the first
            // PO-token setup) can take a while; 1.1.0 gave up too early.
            withTimeoutOrNull(30_000) {
                InnerTubeXPlayer.clearStreamClientFailures()
                // First start behind the filter: the visitor id YouTube needs
                // could not be fetched yet; get it through this server.
                if (com.metrolist.innertube.YouTube.visitorData == null) {
                    com.metrolist.innertube.YouTube.visitorData().getOrNull()?.let { com.metrolist.innertube.YouTube.visitorData = it }
                }
                val cm = appContext.getSystemService<ConnectivityManager>() ?: return@withTimeoutOrNull false
                val data =
                    InnerTubeXPlayer.playerResponseForPlayback(
                        videoId = TEST_VIDEO_ID,
                        audioQuality = AudioQuality.AUTO,
                        connectivityManager = cm,
                    ).onFailure { Diag.log("  port $port resolve failed: ${Diag.describe(it)}") }
                        .getOrNull() ?: return@withTimeoutOrNull false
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
                        clientVia(port, 25).newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
                    }
                // "Connected" must mean "it keeps playing", not just "it
                // starts": YouTube can serve the first seconds and then
                // refuse the rest. So fetch the start, then a piece well
                // past it (where a seek or the rest of the song would be).
                val length = data.format.contentLength ?: 0L
                val pieces =
                    buildList {
                        add(0L to 65_536)
                        if (length > 2_000_000) add(length / 2 to 131_072)
                        else if (length > 400_000) add(length - 140_000 to 131_072)
                    }
                pieces.all { (from, size) ->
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
                            read >= size / 2
                        }
                    }.onFailure { Diag.log("  port $port range $from failed: ${Diag.describe(it)}") }
                        .getOrDefault(false)
                }
            } ?: false.also { Diag.log("  port $port: timed out") }
        Diag.log("  port $port plays=$ok")
        if (!ok) activePort = previous
        return ok
    }

    /** Moves to the next backup that really plays; searches again if none does. */
    private suspend fun failOver() {
        val next = backups.firstOrNull { (server, p) -> server !in badServers && playsThrough(p) }
        if (next != null) {
            backups = backups.dropWhile { it != next }.drop(1)
            activePort = next.second
            saveGood(next.first)
            announce(next.first, 0)
        } else {
            connect(exclude = badServers.toSet() + setOfNotNull((_state.value as? State.Connected)?.server))
        }
    }

    /** While connected: if the server stops answering, move to a backup, else search again. */
    private suspend fun watchHealth() {
        var failures = 0
        while (currentCoroutineContext().isActive && _state.value is State.Connected) {
            delay(45_000)
            val port = activePort.takeIf { it > 0 } ?: return
            val ok =
                runCatching {
                    clientVia(port).newCall(Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().use { it.code == 204 }
                }.getOrDefault(false)
            failures = if (ok) 0 else failures + 1
            if (failures >= 2) {
                failures = 0
                failOver()
            }
        }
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

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private suspend fun <T, R> coroutineScopeAsync(items: List<T>, block: suspend (T) -> R): List<R> =
        kotlinx.coroutines.coroutineScope { items.map { async { block(it) } }.awaitAll() }
}
