package com.retrivedmods.wclient.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log

/**
 * Copies this app's own log output (everything the relay prints about protocols, codecs, packets and
 * errors) into  Downloads/WClient-log.txt  so it can be shared when a server will not join.
 * Only this process is captured, only the last session is kept and the file is capped in size.
 */
object DebugLog {
    private const val TAG = "DebugLog"
    private const val FILE_NAME = "WClient-log.txt"
    private const val MAX_BYTES = 6L * 1024 * 1024

    @Volatile
    private var started = false

    fun start(context: Context) {
        if (started || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        started = true

        Thread({
            try {
                val resolver = context.applicationContext.contentResolver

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

                val process = Runtime.getRuntime().exec(
                    arrayOf("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}")
                )

                val buffer = ByteArray(8192)
                var total = 0L
                process.inputStream.use { input ->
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
            }
        }, "wclient-debug-log").apply { isDaemon = true }.start()
    }
}
