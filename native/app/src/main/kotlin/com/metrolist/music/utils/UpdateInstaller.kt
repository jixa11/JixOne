package com.metrolist.music.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * JixOne: downloads the update APK inside the app and opens the system
 * installer on it, instead of sending the user to a browser download.
 */
object UpdateInstaller {
    sealed interface State {
        data object Idle : State
        data class Downloading(val progress: Float?) : State
        data class Ready(val file: File) : State
        data object NeedsPermission : State
        data object Failed : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var lastUrl: String? = null
    private var apk: File? = null

    fun start(context: Context, url: String) {
        if (_state.value is State.Downloading) return
        val app = context.applicationContext
        lastUrl = url
        job = scope.launch {
            _state.value = State.Downloading(null)
            val file = runCatching { download(app, url) }.getOrNull()
            if (file == null) {
                _state.value = State.Failed
                return@launch
            }
            apk = file
            _state.value = State.Ready(file)
            install(context)
        }
    }

    fun retry(context: Context) {
        lastUrl?.let { start(context, it) }
    }

    fun cancel() {
        job?.cancel()
        _state.value = State.Idle
    }

    /** Opens the system installer, asking for the "install unknown apps" switch first if needed. */
    fun install(context: Context) {
        val file = apk?.takeIf { it.exists() } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        _state.value = State.Ready(file)
    }

    /** Called when the app comes back to the front: finish an install that waited for the permission. */
    fun onResume(context: Context) {
        if (_state.value is State.NeedsPermission &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls())
        ) {
            install(context)
        }
    }

    fun dismiss() {
        if (_state.value !is State.Downloading) _state.value = State.Idle
    }

    private val client =
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()

    private suspend fun download(context: Context, url: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, url.substringAfterLast('/').ifBlank { "JixOne.apk" })
        val part = File(dir, target.name + ".part")
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("empty body")
            val total = body.contentLength()
            var read = 0L
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (isActive) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        _state.value = State.Downloading(if (total > 0) read.toFloat() / total else null)
                    }
                }
            }
            if (!isActive) error("cancelled")
            if (total > 0 && read != total) error("incomplete download")
        }
        if (!part.renameTo(target)) error("rename failed")
        target
    }
}
