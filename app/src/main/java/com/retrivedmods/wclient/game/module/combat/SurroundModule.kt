package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.math.vector.Vector3i
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.floor

class SurroundModule : Module("surround", ModuleCategory.Combat) {

    private val delayMs by intValue("delay_ms", 45, 0..200)
    private val autoSelect by boolValue("auto_select", true)
    private val obsidianOnly by boolValue("obsidian_only", true)
    private val centerPlayer by boolValue("center_player", true)
    private val autoDisable by boolValue("auto_disable", true)
    private val swing by boolValue("swing", true)

    private var stepIndex = 0
    private var lastPlaceMs = 0L
    private var centered = false

    private val offsets = listOf(
        Vector3i.from(1, 0, 0),
        Vector3i.from(-1, 0, 0),
        Vector3i.from(0, 0, 1),
        Vector3i.from(0, 0, -1)
    )

    override fun onEnabled() {
        super.onEnabled()
        resetState()
    }

    override fun onDisabled() {
        super.onDisabled()
        resetState()
    }

    override fun onDisconnect(reason: String) {
        resetState()
    }

    private fun resetState() {
        stepIndex = 0
        lastPlaceMs = 0L
        centered = false
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val now = System.currentTimeMillis()
            val player = session.localPlayer
            val pos = packet.position ?: player.vec3Position

            if (centerPlayer && !centered) {
                val cx = floor(pos.x) + 0.5f
                val cz = floor(pos.z) + 0.5f
                val move = MovePlayerPacket().apply {
                    runtimeEntityId = player.runtimeEntityId
                    position = Vector3f.from(cx, pos.y, cz)
                    rotation = player.vec3Rotation
                    mode = MovePlayerPacket.Mode.NORMAL
                    setOnGround(true)
                }
                session.serverBound(move)
                centered = true
            }

            if (now - lastPlaceMs < delayMs) return
            val slotAndItem = findBlockSlot() ?: return

            if (stepIndex >= offsets.size) {
                if (autoDisable) isEnabled = false
                stepIndex = 0
                return
            }

            val off = offsets[stepIndex]
            val baseX = floor(pos.x).toInt()
            val baseY = floor(pos.y).toInt() - 1
            val baseZ = floor(pos.z).toInt()
            val placePos = Vector3i.from(baseX + off.x, baseY + off.y, baseZ + off.z)

            if (slotAndItem.first != player.inventory.heldItemSlot) {
                val equip = MobEquipmentPacket().apply {
                    runtimeEntityId = player.runtimeEntityId
                    item = slotAndItem.second
                    inventorySlot = slotAndItem.first
                    hotbarSlot = slotAndItem.first
                    containerId = 0
                }
                session.serverBound(equip)
            }

            val tx = InventoryTransactionPacket().apply {
                transactionType = InventoryTransactionType.ITEM_USE
                actionType = 0
                blockPosition = placePos
                blockFace = 1
                hotbarSlot = slotAndItem.first
                itemInHand = slotAndItem.second
                playerPosition = pos
                clickPosition = Vector3f.from(0.5f, 1.0f, 0.5f)
            }
            session.serverBound(tx)

            if (swing) {
                val animate = AnimatePacket().apply {
                    action = AnimatePacket.Action.SWING_ARM
                    runtimeEntityId = player.runtimeEntityId
                }
                session.serverBound(animate)
                session.clientBound(animate)
            }

            stepIndex++
            lastPlaceMs = now
        } catch (_: Throwable) {
        }
    }

    private fun findBlockSlot(): Pair<Int, ItemData>? {
        val inv = session.localPlayer.inventory
        val held = inv.hand
        if (isAllowed(held)) return inv.heldItemSlot.coerceIn(0, 8) to held
        if (!autoSelect) return null
        for (i in 0..8) {
            val item = inv.content.getOrNull(i) ?: continue
            if (isAllowed(item)) return i to item
        }
        return null
    }

    private fun isAllowed(item: ItemData): Boolean {
        if (item === ItemData.AIR || item.count <= 0) return false
        val id = try {
            item.definition?.identifier()?.lowercase().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (obsidianOnly) return id.contains("obsidian")
        return id.isNotEmpty() && !id.contains("sword") && !id.contains("pickaxe") && !id.contains("apple")
    }
}
