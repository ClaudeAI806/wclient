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
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Scaffold v5.
 *
 * Places a block under your feet every tick you are over air, plus the neighbouring cells at the
 * same height. Speed comes from cps_min/cps_max and blocks_per_tick. Any block item in the hotbar
 * can be used.
 *
 * Save Y        : the height is locked to the block you stood on when the module was enabled, so the
 *                 bridge stays on one level while you jump or move.
 * Silent switch : the block is equipped on the server only; the hotbar on your screen does not change.
 *                 The original slot is sent back right after the placement.
 * Reach         : a block is only placed when it is within reach_distance of your feet.
 * Rotation      : NONE   = never change the view.
 *                 NORMAL = always look down at rotation_pitch.
 *                 SMART  = look down only on the ticks where a block is placed.
 *
 * Servers: comma separated host filter, empty = every server.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { NORMAL, KEEP_SLOT, RAPID_SWITCH }
    enum class RotationMode { NONE, NORMAL, SMART }

    private val blockMode by enumValue("block_mode", BlockMode.RAPID_SWITCH, BlockMode::class.java)
    private val rotation by enumValue("rotation", RotationMode.SMART, RotationMode::class.java)
    private val rotationPitch by intValue("rotation_pitch", 80, 30..90)
    private val cpsMin by intValue("cps_min", 18, 1..40)
    private val cpsMax by intValue("cps_max", 22, 1..40)
    private val blocksPerTick by intValue("blocks_per_tick", 1, 1..4)
    private val reachDistance by floatValue("reach_distance", 4.5f, 1f..6f)
    private val saveY by boolValue("save_y", true)
    private val silentSwitch by boolValue("silent_switch", true)
    private val swing by boolValue("swing", true)
    private val allowedServers by stringValue("servers", "", null)

    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var lockedY: Int? = null
    private var lastGroundY: Int? = null
    private var originalSlot = -1
    private var currentSlot = -1
    private var rotateIndex = 0
    private var lastPlaceTime = 0L
    private var nextDelay = 50L

    override val suffix: String?
        get() = blockMode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        clearState()
        rotateIndex = 0
        if (isSessionCreated) {
            originalSlot = session.localPlayer.inventory.heldItemSlot
            currentSlot = originalSlot
        }
    }

    override fun onDisabled() {
        super.onDisabled()
        if (isSessionCreated && originalSlot in 0..8 && currentSlot != originalSlot) {
            sendEquip(originalSlot)
        }
        clearState()
    }

    override fun onDisconnect(reason: String) {
        clearState()
    }

    private fun clearState() {
        knownSolid.clear()
        pending.clear()
        lockedY = null
        lastGroundY = null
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

        // Bedrock reports the position at eye height, so the feet are EYE_HEIGHT lower.
        val feetX = eye.x
        val feetY = eye.y - EYE_HEIGHT
        val feetZ = eye.z
        val tileX = floor(feetX).toInt()
        val tileZ = floor(feetZ).toInt()
        // The block we are standing on (or the one just below the feet).
        val groundY = floor(feetY - 0.01f).toInt()

        if (onGround) {
            knownSolid.add(Vector3i.from(tileX, groundY, tileZ))
            if (lockedY == null) lockedY = groundY
            lastGroundY = groundY
        }
        if (knownSolid.size > 1024) knownSolid.clear()

        // Save Y keeps the height we locked at; otherwise the bridge follows the ground.
        val level = if (saveY) (lockedY ?: groundY) else groundY

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }
        if (now - lastPlaceTime < nextDelay) return

        val feet = Vector3f.from(feetX, feetY, feetZ)
        val eyePos = Vector3f.from(eye.x, eye.y, eye.z)
        // In the air we only fill cells beside us, never the cell we are jumping away from.
        val airborne = !onGround
        if (placeCells(tileX, level, tileZ, packet, now, feet, eyePos, airborne)) {
            lastPlaceTime = now
            val low = minOf(cpsMin, cpsMax).coerceAtLeast(1)
            val high = maxOf(cpsMin, cpsMax).coerceAtLeast(low)
            nextDelay = 1000L / Random.nextInt(low, high + 1)
        }
    }

    /** Fills the cell under the feet first, then the cells around it at the same height. */
    private fun placeCells(
        tileX: Int, level: Int, tileZ: Int,
        packet: PlayerAuthInputPacket, now: Long, feet: Vector3f,
        eyePos: Vector3f, airborne: Boolean
    ): Boolean {
        val candidates = listOf(
            Vector3i.from(tileX, level, tileZ),
            Vector3i.from(tileX + 1, level, tileZ),
            Vector3i.from(tileX - 1, level, tileZ),
            Vector3i.from(tileX, level, tileZ + 1),
            Vector3i.from(tileX, level, tileZ - 1),
        )

        var count = 0
        for (target in candidates) {
            if (count >= blocksPerTick) break
            // While jumping the cell right under us is the one we just left: skip it.
            if (airborne && target.x == tileX && target.z == tileZ) continue
            if (target in knownSolid || target in pending) continue
            if (!withinReach(target, feet)) continue

            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: break

            if (rotation == RotationMode.NORMAL || rotation == RotationMode.SMART) {
                val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
                packet.rotation = Vector3f.from(rotationPitch.toFloat(), yaw, yaw)
            }

            if (placeBlock(support.first, support.second, slot, eyePos)) {
                knownSolid.add(target)
                pending[target] = now
                count++
            }
        }

        if (count > 0 && silentSwitch && originalSlot in 0..8 && currentSlot != originalSlot) {
            // Give the server back the original slot; the screen never changed.
            sendEquip(originalSlot)
        }
        return count > 0
    }

    private fun withinReach(target: Vector3i, feet: Vector3f): Boolean {
        val dx = target.x + 0.5f - feet.x
        val dy = target.y + 0.5f - feet.y
        val dz = target.z + 0.5f - feet.z
        return sqrt(dx * dx + dy * dy + dz * dz) <= reachDistance
    }

    /** If the server rejected a placement, the position is still air: forget it so it can be retried. */
    private fun onServerBlockUpdate(packet: UpdateBlockPacket) {
        val pos = packet.blockPosition ?: return
        if (pending.remove(pos) == null) return
        val definition = packet.definition ?: return
        if (definition.toString().lowercase().contains("air")) {
            knownSolid.remove(pos)
        }
    }

    private fun serverAllowed(): Boolean {
        val list = allowedServers.split(',', ';', ' ', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (list.isEmpty()) return true

        val host: String = readServerHost() ?: return true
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

    /** Any block item in the hotbar can be used (no name filter). */
    private fun pickSlot(): Int? {
        val inv = session.localPlayer.inventory
        val blockSlots = (0..8).filter { isPlaceable(inv.content[it]) }
        if (blockSlots.isEmpty()) return null

        return when (blockMode) {
            BlockMode.NORMAL -> inv.heldItemSlot.takeIf { isPlaceable(inv.content[it]) }
            BlockMode.KEEP_SLOT -> if (currentSlot in blockSlots) currentSlot else blockSlots.first()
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
