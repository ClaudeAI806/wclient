package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class SpeedModule : Module("speed", ModuleCategory.Motion) {

    private val mode by enumValue("mode", Mode.SIMPLE, Mode::class.java)
    private val speed by floatValue("speed", 0.5f, 0.1f..3.0f)
    private val jumpMotion by floatValue("jump", 0.42f, 0.2f..0.8f)
    private val fakeSprint by boolValue("fake_sprint", false)

    private var sprinting = false

    override fun onDisabled() {
        super.onDisabled()
        sprinting = false
    }

    override fun onDisconnect(reason: String) {
        sprinting = false
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val player = session.localPlayer
            val delta = packet.delta ?: return
            val moving = abs(delta.x) > 0.01f || abs(delta.z) > 0.01f

            if (!moving) {
                if (fakeSprint && sprinting) {
                    sprinting = false
                    packet.inputData.add(PlayerAuthInputData.STOP_SPRINTING)
                }
                return
            }

            if (fakeSprint) {
                if (!sprinting) packet.inputData.add(PlayerAuthInputData.START_SPRINTING)
                packet.inputData.add(PlayerAuthInputData.SPRINT_DOWN)
                packet.inputData.add(PlayerAuthInputData.SPRINTING)
                sprinting = true
            }

            val angle = atan2(-delta.x.toDouble(), delta.z.toDouble())
            val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)

            when (mode) {
                Mode.SIMPLE -> {
                    if (onGround) {
                        session.clientBound(SetEntityMotionPacket().apply {
                            runtimeEntityId = player.runtimeEntityId
                            motion = Vector3f.from(
                                (-sin(angle) * speed).toFloat(),
                                jumpMotion,
                                (cos(angle) * speed).toFloat()
                            )
                        })
                    }
                }
                Mode.STRAFE -> {
                    session.clientBound(SetEntityMotionPacket().apply {
                        runtimeEntityId = player.runtimeEntityId
                        motion = Vector3f.from(
                            (-sin(angle) * speed).toFloat(),
                            if (onGround) jumpMotion else player.motionY,
                            (cos(angle) * speed).toFloat()
                        )
                    })
                }
            }
        } catch (_: Throwable) {
        }
    }

    enum class Mode {
        SIMPLE,
        STRAFE
    }
}
