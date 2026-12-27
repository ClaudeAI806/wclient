package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket

class NoFallModule : Module("no_fall", ModuleCategory.Motion) {

    private val mode by enumValue("mode", Mode.PACKET, Mode::class.java)
    private val fallThreshold by floatValue("fall_threshold", 3.0f, 1.5f..8.0f)

    private var startFallY: Float? = null
    private var lastSentMs = 0L

    override fun onEnabled() {
        super.onEnabled()
        startFallY = null
        lastSentMs = 0L
    }

    override fun onDisabled() {
        super.onDisabled()
        startFallY = null
        lastSentMs = 0L
    }

    override fun onDisconnect(reason: String) {
        startFallY = null
        lastSentMs = 0L
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val pos = packet.position ?: return
            val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)

            if (onGround) {
                startFallY = null
                return
            }

            if (startFallY == null || pos.y > startFallY!!) {
                startFallY = pos.y
                return
            }

            val fallen = (startFallY ?: pos.y) - pos.y
            val now = System.currentTimeMillis()
            if (fallen >= fallThreshold && now - lastSentMs >= 80L) {
                when (mode) {
                    Mode.PACKET -> {
                        val move = MovePlayerPacket().apply {
                            runtimeEntityId = session.localPlayer.runtimeEntityId
                            position = pos
                            rotation = packet.rotation ?: session.localPlayer.vec3Rotation
                            this.mode = MovePlayerPacket.Mode.NORMAL
                            setOnGround(true)
                        }
                        session.serverBound(move)
                    }
                    Mode.INPUT -> {
                        packet.inputData.add(PlayerAuthInputData.VERTICAL_COLLISION)
                    }
                }
                startFallY = pos.y
                lastSentMs = now
            }
        } catch (_: Throwable) {
        }
    }

    enum class Mode {
        PACKET,
        INPUT
    }
}
