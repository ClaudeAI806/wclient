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
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket
import kotlin.math.floor
import kotlin.random.Random

/**
 * Scaffold v3.
 *
 * Block modes:
 *  - NORMAL        : uses the block in the currently held slot only.
 *  - KEEP_SLOT     : finds a block in the hotbar, switches once and stays on it.
 *  - RAPID_SWITCH  : cycles through every hotbar slot that holds blocks, one slot per placement.
 *
 * Save Y   : while you are in the air (jumping / falling) blocks keep being placed at the height you
 *            were standing at, so you bridge on one level instead of climbing.
 * Tower    : placing a block under you while jumping straight up (disable to stop upward building).
 * Servers  : comma separated list of server hosts the module is allowed to run on (empty = every server).
 *
 * The relay has no chunk data, so support blocks are tracked locally: the block you stood on and every
 * block this module placed. When the server answers with an UpdateBlockPacket for a position we tried
 * to fill and it is still air, that position is forgotten again and retried.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { NORMAL, KEEP_SLOT, RAPID_SWITCH }

    private val blockMode by enumValue("block_mode", BlockMode.RAPID_SWITCH, BlockMode::class.java)
    private val placeDelay by intValue("place_delay_ms", 40, 0..300)
    private val delayJitter by intValue("delay_jitter_ms", 0, 0..100)
    private val saveY by boolValue("save_y", true)
    private val tower by boolValue("tower", true)
    private val swing by boolValue("swing", true)
    private val restoreSlot by boolValue("restore_slot", true)
    private val allowedServers by stringValue("servers", "", null)

    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var savedBlockY: Int? = null
    private var originalSlot = -1
    private var currentSlot = -1
    private var rotateIndex = 0
    private var lastPlaceTime = 0L
    private var nextDelay = 0L

    override val suffix: String?
        get() = blockMode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        knownSolid.clear()
        pending.clear()
        savedBlockY = null
        rotateIndex = 0
        lastPlaceTime = 0L
        nextDelay = placeDelay.toLong()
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
        pending.clear()
        savedBlockY = null
    }

    override fun onDisconnect(reason: String) {
        knownSolid.clear()
        pending.clear()
        savedBlockY = null
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet

        if (packet is UpdateBlockPacket) {
            onServerBlockUpdate(packet)
            return
        }
        if (packet !is PlayerAuthInputPacket) return
        if (!serverAllowed()) return

        val eye = packet.position ?: return
        val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)
        val jumping = packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)

        val feetY = eye.y - EYE_HEIGHT
        val x = floor(eye.x).toInt()
        val z = floor(eye.z).toInt()
        val currentY = floor(feetY - 0.5f).toInt()

        // Remember the block we are standing on as a valid support block + the height to keep.
        if (onGround) {
            knownSolid.add(Vector3i.from(x, currentY, z))
            savedBlockY = currentY
        }
        if (knownSolid.size > 512) knownSolid.clear()

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }

        if (now - lastPlaceTime < nextDelay) return

        // Save Y: keep the stored height while airborne (unless we clearly went down on purpose).
        val saved = savedBlockY
        val y = when {
            saveY && !onGround && saved != null && currentY >= saved - 3 -> if (tower && jumping) currentY else saved
            else -> currentY
        }

        if (!tower && !onGround && jumping && saved != null && y > saved) return

        val target = Vector3i.from(x, y, z)
        if (target in knownSolid || target in pending) return // already solid / waiting for the server

        val support = findSupport(target) ?: return
        val slot = pickSlot() ?: return
        if (placeBlock(support.first, support.second, slot, eye)) {
            knownSolid.add(target)
            pending[target] = now
            lastPlaceTime = now
            nextDelay = placeDelay.toLong() + if (delayJitter > 0) Random.nextLong(0, delayJitter + 1L) else 0L
        }
    }

    /** If the server rejected a placement the position is still air: forget it so it is retried. */
    private fun onServerBlockUpdate(packet: UpdateBlockPacket) {
        val pos = packet.blockPosition ?: return
        if (pending.remove(pos) == null) return
        val definition = packet.definition ?: return
        val name = definition.toString().lowercase()
        if (name.contains("air")) {
            knownSolid.remove(pos)
        }
    }

    private fun serverAllowed(): Boolean {
        val list = allowedServers.split(',', ';', ' ', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (list.isEmpty()) return true

        val host: String = readServerHost() ?: return true // unknown address: do not lock the user out

        return list.any { host.contains(it) }
    }

    private fun readServerHost(): String? {
        return try {
            session.wRelaySession.wRelay.remoteAddress?.hostName?.lowercase()
        } catch (t: Throwable) {
            null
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

        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 0 // CLICK_BLOCK
            blockPosition = support
            blockFace = face
            hotbarSlot = slot
            itemInHand = item
            playerPosition = playerPos
            clickPosition = clickOffset(face)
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
        private const val PENDING_TIMEOUT_MS = 1500L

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
