package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket

class AirJumpModule : Module("air_jump", ModuleCategory.Motion) {

    private val jumpHeight by floatValue("jump_height", 0.42f, 0.25f..0.8f)

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            if (packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)) {
                val player = session.localPlayer
                session.clientBound(SetEntityMotionPacket().apply {
                    runtimeEntityId = player.runtimeEntityId
                    motion = Vector3f.from(player.motionX, jumpHeight, player.motionZ)
                })
            }
        } catch (_: Throwable) {
        }
    }
}
