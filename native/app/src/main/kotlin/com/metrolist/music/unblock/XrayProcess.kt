package com.metrolist.music.unblock

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The Xray core, run as a child process. The binary ships as
 * lib/<abi>/libxray.so because Android only lets an app execute files from
 * its native library folder.
 */
class XrayProcess private constructor(private val process: Process) {
    val log = ArrayDeque<String>()

    init {
        Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(log) {
                        log.addLast(line)
                        if (log.size > 40) log.removeFirst()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    val isAlive: Boolean get() = process.isAlive

    fun stop() {
        runCatching { process.destroy() }
        runCatching { if (process.isAlive) process.destroyForcibly() }
    }

    companion object {
        fun binary(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libxray.so")

        fun isAvailable(context: Context) = binary(context).exists()

        /** Starts Xray on [config] and waits until [probePort] accepts connections. */
        suspend fun start(context: Context, config: String, probePort: Int): XrayProcess? =
            withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "xray").apply { mkdirs() }
                val file = File(dir, "config.json").apply { writeText(config) }
                val process =
                    runCatching {
                        ProcessBuilder(binary(context).absolutePath, "run", "-c", file.absolutePath)
                            .directory(dir)
                            .redirectErrorStream(true)
                            .apply { environment()["XRAY_LOCATION_ASSET"] = dir.absolutePath }
                            .start()
                    }.getOrNull() ?: return@withContext null
                val xray = XrayProcess(process)
                repeat(40) {
                    if (!process.isAlive) return@withContext null
                    val open =
                        runCatching {
                            Socket().use { it.connect(InetSocketAddress("127.0.0.1", probePort), 200) }
                        }.isSuccess
                    if (open) return@withContext xray
                    delay(100)
                }
                xray.stop()
                null
            }
    }
}
