package com.retrivedmods.wclient.game.module.visual

import android.media.MediaPlayer
import android.util.Log
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import java.io.File

/**
 * Music.
 *
 * Plays audio files from a folder on this phone (mp3, ogg, wav, m4a). Put your songs in the folder
 * named in `folder`, then turn the module on. Turn it off to stop.
 *
 * folder : where the songs are. Default is Download/WClient/music.
 * track  : the file name to start with (empty = the first song).
 * loop   : repeat the current song.
 * volume : 0.0 to 1.0.
 * next   : turn this on to skip to the next song (it turns itself off again).
 *
 * The app needs the "Files and media" (storage) permission to read the folder.
 */
class MusicModule : Module("music", ModuleCategory.Visual) {

    private val folder by stringValue("folder", "/storage/emulated/0/Download/WClient/music", null)
    private val track by stringValue("track", "", null)
    private val loop by boolValue("loop", false)
    private val volume by floatValue("volume", 0.6f, 0f..1f)
    private val next by boolValue("next", false)

    private var player: MediaPlayer? = null
    private var songs: List<File> = emptyList()
    private var index = 0

    override val suffix: String?
        get() = songs.getOrNull(index)?.nameWithoutExtension

    override fun onEnabled() {
        super.onEnabled()
        songs = scanSongs()
        if (songs.isEmpty()) {
            Log.w("MusicModule", "No songs found in $folder")
            return
        }
        index = songs.indexOfFirst { it.name == track }.takeIf { it >= 0 } ?: 0
        play()
    }

    override fun onDisabled() {
        super.onDisabled()
        stop()
    }

    override fun onDisconnect(reason: String) {
        // Music keeps playing on the phone when the server disconnects.
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled) return
        if (next) {
            next = false
            skipToNext()
        }
        player?.let { p ->
            try {
                p.setVolume(volume, volume)
                p.isLooping = loop
            } catch (t: Throwable) {
                // player was released between calls
            }
        }
    }

    private fun scanSongs(): List<File> {
        val dir = File(folder)
        val files = try {
            dir.listFiles()?.toList().orEmpty()
        } catch (t: Throwable) {
            emptyList()
        }
        return files
            .filter { it.isFile && it.extension.lowercase() in AUDIO_EXTENSIONS }
            .sortedBy { it.name.lowercase() }
    }

    private fun play() {
        stopPlayer()
        val song = songs.getOrNull(index) ?: return
        try {
            val p = MediaPlayer()
            p.setDataSource(song.absolutePath)
            p.setVolume(volume, volume)
            p.isLooping = loop
            p.setOnCompletionListener {
                if (!loop) skipToNext()
            }
            p.setOnErrorListener { _, what, extra ->
                Log.e("MusicModule", "Cannot play ${song.name}: $what/$extra")
                skipToNext()
                true
            }
            p.prepare()
            p.start()
            player = p
        } catch (t: Throwable) {
            Log.e("MusicModule", "Cannot start ${song.name}", t)
        }
    }

    private fun skipToNext() {
        if (songs.isEmpty()) return
        index = (index + 1) % songs.size
        play()
    }

    private fun stopPlayer() {
        try {
            player?.stop()
        } catch (t: Throwable) {
            // not started yet
        }
        try {
            player?.release()
        } catch (t: Throwable) {
        }
        player = null
    }

    private fun stop() {
        stopPlayer()
    }

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "ogg", "wav", "m4a")
    }
}
