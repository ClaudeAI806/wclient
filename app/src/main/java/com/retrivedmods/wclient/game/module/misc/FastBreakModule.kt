package com.retrivedmods.wclient.game.module.misc

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType
import org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket

class FastBreakModule : Module("fast_break", ModuleCategory.Misc) {

    private val extraPackets by intValue("extra_packets", 1, 1..4)
    private val delayMs by intValue("delay_ms", 40, 0..250)

    private var lastTriggerMs = 0L

    override fun onEnabled() {
        super.onEnabled()
        lastTriggerMs = 0L
    }

    override fun onDisconnect(reason: String) {
        lastTriggerMs = 0L
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerActionPacket) return

        try {
            if (packet.action != PlayerActionType.START_BREAK) return
            val now = System.currentTimeMillis()
            if (now - lastTriggerMs < delayMs) return
            lastTriggerMs = now

            repeat(extraPackets.coerceIn(1, 4)) {
                val finish = PlayerActionPacket().apply {
                    runtimeEntityId = packet.runtimeEntityId
                    action = PlayerActionType.STOP_BREAK
                    blockPosition = packet.blockPosition
                    resultPosition = packet.resultPosition
                    face = packet.face
                }
                session.serverBound(finish)
            }
        } catch (_: Throwable) {
        }
    }
}
