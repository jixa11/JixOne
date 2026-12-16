package com.metrolist.music.unblock

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * A short in-memory log of the no-filter connection and playback errors,
 * so a user can send exactly what happened ("Send report"). Nothing is
 * stored or sent by itself; it holds no account data.
 */
object Diag {
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(message: String) {
        val line = "${time.format(Date())} $message"
        android.util.Log.i("JixUnblock", message)
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > 400) lines.removeFirst()
        }
    }

    /** "IOException: reset ← SocketException: …" for a whole cause chain. */
    fun describe(t: Throwable?): String =
        generateSequence(t) { it.cause }.take(5).joinToString(" ← ") { "${it.javaClass.simpleName}: ${it.message?.take(160)}" }

    fun report(header: String): String = synchronized(lines) { header + "\n\n" + lines.joinToString("\n") }
}
