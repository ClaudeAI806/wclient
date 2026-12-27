package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3i
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket
import kotlin.math.floor

/**
 * ProtoHax-style BlockFly:
 * Places client-side fake solid blocks directly underneath the player via UpdateBlockPacket
 * so you can walk and rise through mid-air without consuming server blocks.
 */
class BlockFlyModule : Module("block_fly", ModuleCategory.Motion) {

    private val radius by intValue("radius", 1, 0..2)
    private val riseOnJump by boolValue("rise_on_jump", true)
    private val sneakToDescend by boolValue("sneak_descend", true)
    private val autoClear by boolValue("auto_clear", true)
    private val keepDistance by intValue("clear_distance", 4, 2..10)
    private val onlySolidHotbar by boolValue("use_held_block", true)

    private val placedFakeBlocks = LinkedHashSet<Vector3i>()
    private var lastYLevel: Int? = null
    private var cachedBlockDef: BlockDefinition? = null

    private val airDef = BlockDefinition { 0 }

    override fun onEnabled() {
        super.onEnabled()
        placedFakeBlocks.clear()
        lastYLevel = null
    }

    override fun onDisabled() {
        super.onDisabled()
        clearAllFakeBlocks()
        lastYLevel = null
    }

    override fun onDisconnect(reason: String) {
        placedFakeBlocks.clear()
        lastYLevel = null
        cachedBlockDef = null
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val player = session.localPlayer
            val pos = packet.position ?: player.vec3Position
            val blockDef = resolveFakeBlockDefinition() ?: return

            val jumping = packet.inputData.contains(PlayerAuthInputData.JUMPING) ||
                packet.inputData.contains(PlayerAuthInputData.START_JUMPING) ||
                packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)
            val sneaking = packet.inputData.contains(PlayerAuthInputData.SNEAKING)

            val feetY = floor(pos.y).toInt()
            var targetY = if (lastYLevel != null) lastYLevel!! else feetY - 1

            if (riseOnJump && jumping) {
                targetY = feetY - 1
            } else if (sneakToDescend && sneaking) {
                targetY = feetY - 2
            } else if (feetY - 1 < targetY) {
                targetY = feetY - 1
            }
            lastYLevel = targetY

            val centerX = floor(pos.x).toInt()
            val centerZ = floor(pos.z).toInt()

            for (dx in -radius..radius) {
                for (dz in -radius..radius) {
                    val bp = Vector3i.from(centerX + dx, targetY, centerZ + dz)
                    if (placedFakeBlocks.add(bp)) {
                        sendFakeBlock(bp, blockDef)
                    }
                }
            }

            if (autoClear) {
                val it = placedFakeBlocks.iterator()
                while (it.hasNext()) {
                    val bp = it.next()
                    val distX = kotlin.math.abs(bp.x - centerX)
                    val distZ = kotlin.math.abs(bp.z - centerZ)
                    val distY = kotlin.math.abs(bp.y - targetY)
                    if (distX > keepDistance || distZ > keepDistance || distY > 2) {
                        sendFakeBlock(bp, airDef)
                        it.remove()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun resolveFakeBlockDefinition(): BlockDefinition? {
        val inv = session.localPlayer.inventory
        val hand = inv.hand
        if (hand !== ItemData.AIR && hand.blockDefinition != null && (hand.blockDefinition?.runtimeId() ?: 0) != 0) {
            cachedBlockDef = hand.blockDefinition
            return cachedBlockDef
        }
        if (onlySolidHotbar && cachedBlockDef != null) {
            return cachedBlockDef
        }
        for (slot in 0..8) {
            val item = inv.content.getOrNull(slot) ?: continue
            val def = item.blockDefinition
            if (def != null && def.runtimeId() != 0) {
                cachedBlockDef = def
                return def
            }
        }
        return cachedBlockDef
    }

    private fun sendFakeBlock(pos: Vector3i, def: BlockDefinition) {
        val pkt = UpdateBlockPacket().apply {
            blockPosition = pos
            definition = def
            dataLayer = 0
            flags.addAll(UpdateBlockPacket.FLAG_ALL_PRIORITY)
        }
        session.clientBound(pkt)
    }

    private fun clearAllFakeBlocks() {
        if (!isSessionCreated) {
            placedFakeBlocks.clear()
            return
        }
        try {
            for (bp in placedFakeBlocks) {
                sendFakeBlock(bp, airDef)
            }
        } catch (_: Throwable) {
        } finally {
            placedFakeBlocks.clear()
        }
    }
}
