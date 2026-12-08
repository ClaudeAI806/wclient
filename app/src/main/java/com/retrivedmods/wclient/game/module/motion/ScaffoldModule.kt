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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Scaffold v4.
 *
 * The target is the block one level below your feet, `look_ahead` blocks in the direction you walk.
 * Standing still, it is the block right under you. A block can only be placed next to a block we
 * already know is solid (the ground you stand on, or one we placed), which is also what the server checks.
 *
 * Rotation : NONE keeps your view, BACK looks down at the block behind you (pitch is sent in the packet).
 * CPS      : placements per second are picked between cps_min and cps_max.
 * Servers  : comma separated host filter, empty = every server.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { NORMAL, KEEP_SLOT, RAPID_SWITCH }
    enum class RotationMode { NONE, BACK }

    private val blockMode by enumValue("block_mode", BlockMode.RAPID_SWITCH, BlockMode::class.java)
    private val rotationMode by enumValue("rotation", RotationMode.BACK, RotationMode::class.java)
    private val rotationPitch by intValue("rotation_pitch", 80, 30..90)
    private val cpsMin by intValue("cps_min", 12, 1..30)
    private val cpsMax by intValue("cps_max", 16, 1..30)
    private val lookAhead by floatValue("look_ahead", 0.7f, 0f..1.5f)
    private val swing by boolValue("swing", true)
    private val restoreSlot by boolValue("restore_slot", true)
    private val allowedServers by stringValue("servers", "", null)

    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var originalSlot = -1
    private var currentSlot = -1
    private var rotateIndex = 0
    private var lastPlaceTime = 0L
    private var nextDelay = 60L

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
        if (isSessionCreated && restoreSlot && originalSlot in 0..8 && currentSlot != originalSlot) {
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
        val tileY = floor(feetY).toInt()
        val tileZ = floor(feetZ).toInt()

        // The block we stand on is solid: this is the first support block we know about.
        if (onGround) knownSolid.add(Vector3i.from(tileX, tileY - 1, tileZ))
        if (knownSolid.size > 1024) knownSolid.clear()

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }
        if (now - lastPlaceTime < nextDelay) return

        val playerPos = Vector3f.from(feetX, eye.y, feetZ)
        val dir = walkDirection(packet)

        val target = if (dir == null) {
            // Standing still: fill the block right under the feet.
            Vector3i.from(tileX, tileY - 1, tileZ)
        } else {
            // Walking: the block one level down, `look_ahead` blocks in front of the feet.
            val aheadX = feetX + dir.first * (0.5f + lookAhead)
            val aheadZ = feetZ + dir.second * (0.5f + lookAhead)
            Vector3i.from(floor(aheadX).toInt(), tileY - 1, floor(aheadZ).toInt())
        }

        tryPlace(target, packet, now, playerPos)
    }

    private fun tryPlace(target: Vector3i, packet: PlayerAuthInputPacket, now: Long, playerPos: Vector3f) {
        if (target in knownSolid || target in pending) return

        val support = findSupport(target) ?: return
        val slot = pickSlot() ?: return

        if (rotationMode == RotationMode.BACK) {
            // Look down at the block we are placing on.
            val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
            packet.rotation = Vector3f.from(rotationPitch.toFloat(), yaw, yaw)
        }

        if (placeBlock(support.first, support.second, slot, playerPos)) {
            knownSolid.add(target)
            pending[target] = now
            lastPlaceTime = now
            val low = minOf(cpsMin, cpsMax).coerceAtLeast(1)
            val high = maxOf(cpsMin, cpsMax).coerceAtLeast(low)
            nextDelay = 1000L / Random.nextInt(low, high + 1)
        }
    }

    /** Unit vector (x, z) of the horizontal direction we walk in, or null when standing still. */
    private fun walkDirection(packet: PlayerAuthInputPacket): Pair<Float, Float>? {
        val yawDeg = packet.rotation?.y ?: session.localPlayer.rotationYaw
        val yaw = Math.toRadians(yawDeg.toDouble())
        val input = packet.inputData

        val forward = (if (input.contains(PlayerAuthInputData.UP)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.DOWN)) 1f else 0f)
        val strafe = (if (input.contains(PlayerAuthInputData.RIGHT)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.LEFT)) 1f else 0f)

        if (forward != 0f || strafe != 0f) {
            val dx = (-sin(yaw) * forward - cos(yaw) * strafe).toFloat()
            val dz = (cos(yaw) * forward - sin(yaw) * strafe).toFloat()
            val len = sqrt(dx * dx + dz * dz)
            if (len > 1e-4f) return dx / len to dz / len
        }

        // No movement keys: use the real motion if we are moving.
        val player = session.localPlayer
        val mx = player.motionX
        val mz = player.motionZ
        val speed = sqrt(mx * mx + mz * mz)
        if (speed > 0.02f) return mx / speed to mz / speed
        return null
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
