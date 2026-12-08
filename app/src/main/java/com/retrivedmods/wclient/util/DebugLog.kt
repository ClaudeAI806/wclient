package com.retrivedmods.wclient.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log

/**
 * Copies this app's own log output (relay protocol/codec messages, errors) into
 * Downloads/WClient-log.txt so it can be shared when a server will not join.
 * It can be switched on and off (menu button "Log"); the choice is remembered.
 */
object DebugLog {
    private const val TAG = "DebugLog"
    private const val FILE_NAME = "WClient-log.txt"
    private const val MAX_BYTES = 6L * 1024 * 1024
    private const val PREFS = "wclient_debug"
    private const val KEY_ENABLED = "log_enabled"

    @Volatile
    private var process: Process? = null

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) start(context) else stop()
    }

    @Synchronized
    fun start(context: Context) {
        if (process != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!isEnabled(context)) return

        val resolver = context.applicationContext.contentResolver
        val logcat = try {
            Runtime.getRuntime().exec(arrayOf("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}"))
        } catch (t: Throwable) {
            Log.e(TAG, "Could not start logcat", t)
            return
        }
        process = logcat

        Thread({
            try {
                // Remove the previous log (only files this app created can be deleted).
                try {
                    resolver.delete(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        "${MediaStore.Downloads.DISPLAY_NAME}=?",
                        arrayOf(FILE_NAME)
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not remove old log", t)
                }

                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@Thread
                val out = resolver.openOutputStream(uri) ?: return@Thread

                val buffer = ByteArray(8192)
                var total = 0L
                logcat.inputStream.use { input ->
                    out.use { sink ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (total < MAX_BYTES) {
                                sink.write(buffer, 0, read)
                                sink.flush()
                                total += read
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Debug log capture stopped", t)
            } finally {
                synchronized(this) {
                    if (process === logcat) process = null
                }
            }
        }, "wclient-debug-log").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        try {
            process?.destroy()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not stop logcat", t)
        }
        process = null
    }
}
