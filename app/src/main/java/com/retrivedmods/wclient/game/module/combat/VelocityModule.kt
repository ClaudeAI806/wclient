package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket

class VelocityModule : Module("velocity", ModuleCategory.Combat) {

    private val mode by enumValue("mode", Mode.VANILLA, Mode::class.java)
    private val horizontal by floatValue("horizontal", 0.0f, 0.0f..1.0f)
    private val vertical by floatValue("vertical", 0.0f, 0.0f..1.0f)

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is SetEntityMotionPacket) return

        try {
            if (packet.runtimeEntityId != session.localPlayer.runtimeEntityId) return
            when (mode) {
                Mode.VANILLA -> interceptablePacket.intercept()
                Mode.SIMPLE -> {
                    val m = packet.motion ?: return
                    packet.motion = Vector3f.from(
                        m.x * horizontal,
                        m.y * vertical,
                        m.z * horizontal
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    enum class Mode {
        VANILLA,
        SIMPLE
    }
}
