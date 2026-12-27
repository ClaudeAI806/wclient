package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket

class BlinkModule : Module("blink", ModuleCategory.Motion) {

    private val autoPulse by boolValue("auto_pulse", false)
    private val pulseMs by intValue("pulse_ms", 1000, 200..4000)
    private val maxPackets by intValue("max_packets", 60, 10..200)

    private val buffer = mutableListOf<PlayerAuthInputPacket>()
    private var lastFlushMs = 0L

    override fun onEnabled() {
        super.onEnabled()
        buffer.clear()
        lastFlushMs = System.currentTimeMillis()
    }

    override fun onDisabled() {
        super.onDisabled()
        flushBuffer()
    }

    override fun onDisconnect(reason: String) {
        buffer.clear()
        lastFlushMs = 0L
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val now = System.currentTimeMillis()
            if (buffer.size >= maxPackets || (autoPulse && now - lastFlushMs >= pulseMs)) {
                flushBuffer()
                lastFlushMs = now
                return
            }

            buffer.add(packet)
            interceptablePacket.intercept()
        } catch (_: Throwable) {
        }
    }

    private fun flushBuffer() {
        if (!isSessionCreated) {
            buffer.clear()
            return
        }
        try {
            val copy = buffer.toList()
            buffer.clear()
            for (p in copy) {
                session.serverBound(p)
            }
        } catch (_: Throwable) {
            buffer.clear()
        }
    }
}
