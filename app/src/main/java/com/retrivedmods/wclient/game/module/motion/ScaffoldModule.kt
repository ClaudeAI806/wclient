package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.math.vector.Vector3i
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.floor

/**
 * Scaffold (v2).
 *
 * Block modes:
 *  - NORMAL        : uses the block in the currently held slot only.
 *  - KEEP_SLOT     : finds a block in the hotbar, switches once and stays on it.
 *  - RAPID_SWITCH  : cycles through every hotbar slot that holds blocks, one slot per placement.
 *
 * NOTE: the relay has no world/chunk data, so support blocks are tracked locally:
 * the block you stood on (ground contact) + every block this module placed.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { NORMAL, KEEP_SLOT, RAPID_SWITCH }

    private val blockMode by enumValue("block_mode", BlockMode.RAPID_SWITCH, BlockMode::class.java)
    private val placeDelay by intValue("place_delay_ms", 40, 0..300)
    private val swing by boolValue("swing", true)
    private val restoreSlot by boolValue("restore_slot", true)

    private val knownSolid = HashSet<Vector3i>()
    private var originalSlot = -1
    private var currentSlot = -1
    private var rotateIndex = 0
    private var lastPlaceTime = 0L

    override val suffix: String?
        get() = blockMode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        knownSolid.clear()
        rotateIndex = 0
        lastPlaceTime = 0L
        if (isSessionCreated) {
            originalSlot = session.localPlayer.inventory.heldItemSlot
            currentSlot = originalSlot
        }
    }

    override fun onDisabled() {
        super.onDisabled()
        if (isSessionCreated && restoreSlot && originalSlot in 0..8 && currentSlot != originalSlot) {
            sendEquip(originalSlot)
        }
        knownSolid.clear()
    }

    override fun onDisconnect(reason: String) {
        knownSolid.clear()
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet as? PlayerAuthInputPacket ?: return

        val eye = packet.position
        val feetY = eye.y - EYE_HEIGHT
        val x = floor(eye.x).toInt()
        val z = floor(eye.z).toInt()
        val y = floor(feetY - 0.5f).toInt()

        // Remember the block we are standing on as a valid support block.
        if (packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)) {
            knownSolid.add(Vector3i.from(x, y, z))
        }
        if (knownSolid.size > 512) knownSolid.clear()

        val now = System.currentTimeMillis()
        if (now - lastPlaceTime < placeDelay) return

        val target = Vector3i.from(x, y, z)
        if (target in knownSolid) return // already solid under us

        val support = findSupport(target) ?: return
        val slot = pickSlot() ?: return
        if (placeBlock(support.first, support.second, slot, eye)) {
            knownSolid.add(target)
            lastPlaceTime = now
        }
    }

    /** Returns (supportBlock, face) for a known solid neighbour of [target]. */
    private fun findSupport(target: Vector3i): Pair<Vector3i, Int>? {
        for ((dx, dy, dz, face) in NEIGHBOURS) {
            val n = Vector3i.from(target.x + dx, target.y + dy, target.z + dz)
            if (n in knownSolid) return n to face
        }
        return null
    }

    private fun pickSlot(): Int? {
        val inv = session.localPlayer.inventory
        val blockSlots = (0..8).filter { isPlaceable(inv.content[it]) }
        if (blockSlots.isEmpty()) return null

        return when (blockMode) {
            BlockMode.NORMAL -> inv.heldItemSlot.takeIf { isPlaceable(inv.content[it]) }
            BlockMode.KEEP_SLOT -> {
                if (currentSlot in blockSlots) currentSlot else blockSlots.first()
            }
            BlockMode.RAPID_SWITCH -> {
                rotateIndex = (rotateIndex + 1) % blockSlots.size
                blockSlots[rotateIndex]
            }
        }
    }

    private fun isPlaceable(item: ItemData): Boolean =
        !item.isNull && item.count > 0 && item.blockDefinition != null

    private fun placeBlock(support: Vector3i, face: Int, slot: Int, playerPos: Vector3f): Boolean {
        val inv = session.localPlayer.inventory
        val item = inv.content[slot]
        if (!isPlaceable(item)) return false

        if (slot != currentSlot) sendEquip(slot)

        val click = clickOffset(face)
        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 0 // CLICK_BLOCK
            blockPosition = support
            blockFace = face
            hotbarSlot = slot
            itemInHand = item
            playerPosition = playerPos
            clickPosition = click
            headPosition = playerPos
            blockDefinition = item.blockDefinition
            triggerType = ItemUseTransaction.TriggerType.PLAYER_INPUT
            clientInteractPrediction = ItemUseTransaction.PredictedResult.SUCCESS
        })

        if (swing) session.localPlayer.swing()
        return true
    }

    private fun sendEquip(slot: Int) {
        val item = session.localPlayer.inventory.content[slot]
        session.serverBound(MobEquipmentPacket().apply {
            runtimeEntityId = session.localPlayer.runtimeEntityId
            this.item = item
            inventorySlot = slot
            hotbarSlot = slot
            containerId = 0
        })
        currentSlot = slot
    }

    private fun clickOffset(face: Int): Vector3f = when (face) {
        0 -> Vector3f.from(0.5f, 0f, 0.5f)
        1 -> Vector3f.from(0.5f, 1f, 0.5f)
        2 -> Vector3f.from(0.5f, 0.5f, 0f)
        3 -> Vector3f.from(0.5f, 0.5f, 1f)
        4 -> Vector3f.from(0f, 0.5f, 0.5f)
        else -> Vector3f.from(1f, 0.5f, 0.5f)
    }

    private data class Neighbour(val dx: Int, val dy: Int, val dz: Int, val face: Int)

    companion object {
        private const val EYE_HEIGHT = 1.62f

        // neighbour offset (from target) -> face to click on that neighbour
        private val NEIGHBOURS = listOf(
            Neighbour(0, -1, 0, 1),  // block below  -> click its top
            Neighbour(1, 0, 0, 4),   // +x neighbour -> click its west face
            Neighbour(-1, 0, 0, 5),  // -x neighbour -> click its east face
            Neighbour(0, 0, 1, 2),   // +z neighbour -> click its north face
            Neighbour(0, 0, -1, 3),  // -z neighbour -> click its south face
        )
    }
}
