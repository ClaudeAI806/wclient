package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket

class AutoCritsModule : Module("auto_crits", ModuleCategory.Combat) {

    private val mode by enumValue("mode", CritMode.PACKET, CritMode::class.java)
    private val hopHeight by floatValue("hop_height", 0.11f, 0.05f..0.42f)
    private val cooldownMs by intValue("cooldown", 150, 50..500)
    private val stopSprint by boolValue("stop_sprint", true)
    private val onlyOnGround by boolValue("only_ground", true)

    private var lastCritTime = 0L
    private var grounded = true
    private var pendingHop = false

    override fun onEnabled() {
        super.onEnabled()
        lastCritTime = 0L
        pendingHop = false
    }

    override fun onDisabled() {
        super.onDisabled()
        pendingHop = false
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet

        if (packet is PlayerAuthInputPacket) {
            grounded = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)

            if (pendingHop) {
                pendingHop = false
                if (stopSprint && packet.inputData.contains(PlayerAuthInputData.SPRINTING)) {
                    packet.inputData.remove(PlayerAuthInputData.SPRINTING)
                    packet.inputData.add(PlayerAuthInputData.STOP_SPRINTING)
                }

                when (mode) {
                    CritMode.MINI_HOP -> sendMotionHop(hopHeight)
                    CritMode.JUMP -> packet.inputData.add(PlayerAuthInputData.START_JUMPING)
                    CritMode.PACKET -> {}
                }
            }
            return
        }

        if (packet is InventoryTransactionPacket &&
            packet.transactionType == InventoryTransactionType.ITEM_USE_ON_ENTITY &&
            packet.actionType == 1
        ) {
            if (onlyOnGround && !grounded) return

            val now = System.currentTimeMillis()
            if (now - lastCritTime < cooldownMs) return
            lastCritTime = now

            when (mode) {
                CritMode.PACKET -> sendPacketCrit()
                CritMode.MINI_HOP, CritMode.JUMP -> pendingHop = true
            }
        }
    }

    private fun sendPacketCrit() {
        val player = session.localPlayer
        val basePos = player.vec3Position
        val rot = player.vec3Rotation

        // Send a short upward step followed by a downward airborne step
        val offsets = floatArrayOf(hopHeight, 0.0f)
        for (offsetY in offsets) {
            val movePacket = MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = Vector3f.from(basePos.x, basePos.y + offsetY, basePos.z)
                rotation = rot
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(false)
                tick = player.tickExists
            }
            session.serverBound(movePacket)
        }
    }

    private fun sendMotionHop(height: Float) {
        val player = session.localPlayer
        val motionPacket = SetEntityMotionPacket().apply {
            runtimeEntityId = player.runtimeEntityId
            motion = Vector3f.from(player.motionX, height, player.motionZ)
        }
        session.clientBound(motionPacket)
    }

    enum class CritMode {
        PACKET,
        MINI_HOP,
        JUMP
    }
}