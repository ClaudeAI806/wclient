package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.cos
import kotlin.math.sin

class ClipModule : Module("clip", ModuleCategory.Motion) {

    private val mode by enumValue("mode", Mode.HORIZONTAL, Mode::class.java)
    private val distance by floatValue("distance", 2.0f, -6.0f..6.0f)
    private val autoDisable by boolValue("auto_disable", true)

    private var executed = false

    override fun onEnabled() {
        super.onEnabled()
        executed = false
    }

    override fun onDisabled() {
        super.onDisabled()
        executed = false
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated || executed) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val player = session.localPlayer
            val pos = packet.position ?: player.vec3Position
            val rot = packet.rotation ?: player.vec3Rotation

            val target = when (mode) {
                Mode.HORIZONTAL -> {
                    val yawRad = Math.toRadians(rot.y.toDouble())
                    Vector3f.from(
                        pos.x + (-sin(yawRad) * distance).toFloat(),
                        pos.y,
                        pos.z + (cos(yawRad) * distance).toFloat()
                    )
                }
                Mode.VERTICAL -> Vector3f.from(pos.x, pos.y + distance, pos.z)
            }

            val move = MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = target
                rotation = rot
                this.mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(true)
            }
            session.serverBound(move)
            session.clientBound(move)

            executed = true
            if (autoDisable) {
                isEnabled = false
            }
        } catch (_: Throwable) {
        }
    }

    enum class Mode {
        HORIZONTAL,
        VERTICAL
    }
}
