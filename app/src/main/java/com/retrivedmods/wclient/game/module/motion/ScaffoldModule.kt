package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.ActionBarManager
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
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Scaffold v6 (rewritten).
 *
 * Places blocks under / around you while you walk, so you can bridge over gaps.
 *
 * What changed compared to v5:
 *  - Ground learning is exact: a block is only remembered as solid when the whole hitbox is inside
 *    one tile (so the support can only be that tile). v5 marked air tiles at the edge as solid and
 *    then never placed anything there.
 *  - Blocks the server confirms (UpdateBlockPacket) are learned too, air removes them again.
 *  - Expand      : also fills 1-4 tiles in the direction you are moving.
 *  - Tower       : holding jump keeps placing under your feet while you go up.
 *  - Block count : optional action bar counter of the blocks left in the hotbar.
 *  - LARGEST_STACK block mode.
 *
 * Save Y        : the bridge level is held while you are in the air and refreshed when you land.
 * Silent switch : the block is equipped on the server only, the original slot is restored after.
 * Rotation      : NONE = never change view, NORMAL = always look down, SMART = only on place ticks.
 * Servers       : comma separated host filter, empty = every server.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { NORMAL, KEEP_SLOT, RAPID_SWITCH, LARGEST_STACK }
    enum class RotationMode { NONE, NORMAL, SMART }

    private val blockMode by enumValue("block_mode", BlockMode.KEEP_SLOT, BlockMode::class.java)
    private val rotation by enumValue("rotation", RotationMode.SMART, RotationMode::class.java)
    private val rotationPitch by intValue("rotation_pitch", 80, 30..90)
    private val cpsMin by intValue("cps_min", 18, 1..40)
    private val cpsMax by intValue("cps_max", 22, 1..40)
    private val blocksPerTick by intValue("blocks_per_tick", 1, 1..4)
    private val reachDistance by floatValue("reach_distance", 4.5f, 1f..6f)
    private val expand by intValue("expand", 0, 0..4)
    private val saveY by boolValue("save_y", true)
    private val tower by boolValue("tower", false)
    private val silentSwitch by boolValue("silent_switch", true)
    private val swing by boolValue("swing", true)
    private val showBlockCount by boolValue("block_count", false)
    private val allowedServers by stringValue("servers", "", null)

    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var lockedY: Int? = null
    private var originalSlot = -1
    private var currentSlot = -1
    private var rotateIndex = 0
    private var lastPlaceTime = 0L
    private var nextDelay = 50L
    private var lastCountTime = 0L
    private var countShown = false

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
        clearBlockCount()
    }

    override fun onDisconnect(reason: String) {
        clearState()
    }

    private fun clearState() {
        knownSolid.clear()
        pending.clear()
        lockedY = null
    }

    private fun clearBlockCount() {
        if (!countShown) return
        countShown = false
        ActionBarManager.removeModule("scaffold")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packets -------------------------------------------------------------------------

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
        val jumpHeld = packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)

        // Bedrock reports the position at eye height, so the feet are EYE_HEIGHT lower.
        val feetX = eye.x
        val feetY = eye.y - EYE_HEIGHT
        val feetZ = eye.z
        val tileX = floor(feetX).toInt()
        val tileZ = floor(feetZ).toInt()
        val groundY = floor(feetY - 0.01f).toInt()

        if (onGround) {
            // Hitbox is 0.6 wide: if the centre is 0.3..0.7 inside the tile, the whole hitbox is
            // over this tile, so this tile is certainly what holds us up.
            val fx = feetX - floor(feetX)
            val fz = feetZ - floor(feetZ)
            val fullyInside = fx in 0.3f..0.7f && fz in 0.3f..0.7f
            if (fullyInside || knownSolid.isEmpty()) {
                knownSolid.add(Vector3i.from(tileX, groundY, tileZ))
                lockedY = groundY
            }
        }
        if (knownSolid.size > 2048) knownSolid.clear()

        val towering = tower && jumpHeld
        val level = if (saveY && !towering) (lockedY ?: groundY) else groundY

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }

        if (showBlockCount) updateBlockCount(now) else clearBlockCount()

        if (now - lastPlaceTime < nextDelay) return

        val feet = Vector3f.from(feetX, feetY, feetZ)
        val eyePos = Vector3f.from(eye.x, eye.y, eye.z)
        val (stepX, stepZ) = moveDirection(packet)

        if (placeCells(tileX, level, tileZ, stepX, stepZ, packet, now, feet, eyePos)) {
            lastPlaceTime = now
            val low = minOf(cpsMin, cpsMax).coerceAtLeast(1)
            val high = maxOf(cpsMin, cpsMax).coerceAtLeast(low)
            nextDelay = 1000L / Random.nextInt(low, high + 1)
        }
    }

    /** Unit step (-1/0/1 on x and z) of the dominant movement axis, (0,0) when standing still. */
    private fun moveDirection(packet: PlayerAuthInputPacket): Pair<Int, Int> {
        val d = packet.delta ?: return 0 to 0
        val ax = abs(d.x)
        val az = abs(d.z)
        if (ax < 0.01f && az < 0.01f) return 0 to 0
        return if (ax >= az) (if (d.x > 0) 1 else -1) to 0 else 0 to (if (d.z > 0) 1 else -1)
    }

    /** Cells to fill, in priority order: under feet, tiles ahead (expand), then the 4 neighbours. */
    private fun placeCells(
        tileX: Int, level: Int, tileZ: Int, stepX: Int, stepZ: Int,
        packet: PlayerAuthInputPacket, now: Long, feet: Vector3f, eyePos: Vector3f
    ): Boolean {
        val candidates = ArrayList<Vector3i>()
        candidates += Vector3i.from(tileX, level, tileZ)
        if (stepX != 0 || stepZ != 0) {
            for (i in 1..expand) {
                candidates += Vector3i.from(tileX + stepX * i, level, tileZ + stepZ * i)
            }
        }
        candidates += Vector3i.from(tileX + 1, level, tileZ)
        candidates += Vector3i.from(tileX - 1, level, tileZ)
        candidates += Vector3i.from(tileX, level, tileZ + 1)
        candidates += Vector3i.from(tileX, level, tileZ - 1)

        var count = 0
        for (target in candidates) {
            if (count >= blocksPerTick) break
            if (target in knownSolid || target in pending) continue
            if (!withinReach(target, feet)) continue

            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: break

            if (rotation != RotationMode.NONE) {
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

    /** Server told us what a block really is: learn solids, forget air (rejected placements too). */
    private fun onServerBlockUpdate(packet: UpdateBlockPacket) {
        val pos = packet.blockPosition ?: return
        val wasPending = pending.remove(pos) != null
        val definition = packet.definition ?: return
        val isAir = definition.toString().lowercase().contains("air")
        if (isAir) {
            knownSolid.remove(pos)
        } else if (wasPending || knownSolid.size < 1024) {
            knownSolid.add(pos)
        }
    }

    // ---- server filter -------------------------------------------------------------------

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

    // ---- block / slot selection ----------------------------------------------------------

    /** Returns (supportBlock, face) for a known solid neighbour of [target]. */
    private fun findSupport(target: Vector3i): Pair<Vector3i, Int>? {
        for ((dx, dy, dz, face) in NEIGHBOURS) {
            val n = Vector3i.from(target.x + dx, target.y + dy, target.z + dz)
            if (n in knownSolid) return n to face
        }
        return null
    }

    private fun blockSlots(): List<Int> {
        val inv = session.localPlayer.inventory
        return (0..8).filter { isPlaceable(inv.content[it]) }
    }

    private fun pickSlot(): Int? {
        val inv = session.localPlayer.inventory
        val slots = blockSlots()
        if (slots.isEmpty()) return null

        return when (blockMode) {
            BlockMode.NORMAL -> inv.heldItemSlot.takeIf { isPlaceable(inv.content[it]) }
            BlockMode.KEEP_SLOT -> if (currentSlot in slots) currentSlot else slots.first()
            BlockMode.RAPID_SWITCH -> {
                rotateIndex = (rotateIndex + 1) % slots.size
                slots[rotateIndex]
            }
            BlockMode.LARGEST_STACK -> slots.maxByOrNull { inv.content[it].count }
        }
    }

    private fun isPlaceable(item: ItemData): Boolean =
        !item.isNull && item.count > 0 && item.blockDefinition != null

    private fun updateBlockCount(now: Long) {
        if (now - lastCountTime < 500L) return
        lastCountTime = now
        val inv = session.localPlayer.inventory
        val total = blockSlots().sumOf { inv.content[it].count }
        ActionBarManager.updateModule("scaffold", "§bBlocks: §f$total")
        ActionBarManager.display(session)
        countShown = true
    }

    // ---- placing -------------------------------------------------------------------------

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
