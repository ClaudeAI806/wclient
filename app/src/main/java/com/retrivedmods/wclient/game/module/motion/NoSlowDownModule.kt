package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs

class NoSlowDownModule : Module("no_slow_down", ModuleCategory.Motion) {

    private val keepSprint by boolValue("keep_sprint", true)
    private val stripUsingFlag by boolValue("strip_using_flag", true)

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            if (stripUsingFlag && packet.inputData.contains(PlayerAuthInputData.START_USING_ITEM)) {
                packet.inputData.remove(PlayerAuthInputData.START_USING_ITEM)
            }

            val delta = packet.delta
            val moving = delta != null && (abs(delta.x) > 0.01f || abs(delta.z) > 0.01f)
            if (keepSprint && moving) {
                packet.inputData.remove(PlayerAuthInputData.STOP_SPRINTING)
                packet.inputData.add(PlayerAuthInputData.SPRINTING)
                packet.inputData.add(PlayerAuthInputData.SPRINT_DOWN)
            }
        } catch (_: Throwable) {
        }
    }
}
