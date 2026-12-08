package com.retrivedmods.wclient.game.module.world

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
 * Auto House.
 *
 * Builds a small hut around YOUR position: a square of walls (size x size) with one door gap, walls
 * `height` blocks tall, and a roof. It is built once per enable, on the ground you stand on. It never
 * targets other players. Use it only where building is allowed.
 *
 * size         : side length of the square (3 to 7).
 * height       : wall height in blocks (2 to 4).
 * door         : the gap in the wall (NORTH, SOUTH, EAST, WEST).
 * roof         : build a roof.
 * delay_ms     : wait between placements, plus a random part (delay_jitter_ms).
 * rotation     : NONE, NORMAL, SMART (look down only when placing).
 * silent_switch: the block is switched on the server only.
 */
class AutoHouseModule : Module("auto_house", ModuleCategory.World) {

    enum class Door { NORTH, SOUTH, EAST, WEST }
    enum class RotationMode { NONE, NORMAL, SMART }

    private val size by intValue("size", 3, 3..7)
    private val height by intValue("height", 3, 2..4)
    private val door by enumValue("door", Door.SOUTH, Door::class.java)
    private val roof by boolValue("roof", true)
    private val delayMs by intValue("delay_ms", 80, 0..500)
    private val delayJitterMs by intValue("delay_jitter_ms", 20, 0..200)
    private val rotation by enumValue("rotation", RotationMode.SMART, RotationMode::class.java)
    private val rotationPitch by intValue("rotation_pitch", 80, 30..90)
    private val reachDistance by floatValue("reach_distance", 4.5f, 1f..6f)
    private val silentSwitch by boolValue("silent_switch", true)
    private val swing by boolValue("swing", true)

    private var plan: List<Vector3i> = emptyList()
    private var planBase: Vector3i? = null
    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var originalSlot = -1
    private var currentSlot = -1
    private var lastPlaceTime = 0L

    override fun onEnabled() {
        super.onEnabled()
        plan = emptyList()
        planBase = null
        knownSolid.clear()
        pending.clear()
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
        plan = emptyList()
        planBase = null
        knownSolid.clear()
        pending.clear()
    }

    override fun onDisconnect(reason: String) {
        plan = emptyList()
        planBase = null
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

        val eye = packet.position ?: return
        val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)
        val feetX = eye.x
        val feetY = eye.y - EYE_HEIGHT
        val feetZ = eye.z
        val baseX = floor(feetX).toInt()
        val baseZ = floor(feetZ).toInt()
        val baseY = floor(feetY + 0.01f).toInt()

        // The ground under you is solid; the house is planned once, from this spot.
        if (onGround) {
            for (dx in -size..size) for (dz in -size..size) knownSolid.add(Vector3i.from(baseX + dx, baseY - 1, baseZ + dz))
        }
        if (plan.isEmpty() && onGround) {
            planBase = Vector3i.from(baseX, baseY, baseZ)
            plan = buildPlan(baseX, baseY, baseZ)
        }
        if (plan.isEmpty()) return

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }
        val wait = delayMs + if (delayJitterMs > 0) Random.nextLong(0, delayJitterMs + 1L) else 0L
        if (now - lastPlaceTime < wait) return

        val feet = Vector3f.from(feetX, feetY, feetZ)
        val eyePos = Vector3f.from(eye.x, eye.y, eye.z)
        for (target in plan) {
            if (target in knownSolid || target in pending) continue
            if (!withinReach(target, feet)) continue
            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: return

            if (rotation == RotationMode.NORMAL || rotation == RotationMode.SMART) {
                val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
                packet.rotation = Vector3f.from(rotationPitch.toFloat(), yaw, yaw)
            }

            if (placeBlock(support.first, support.second, slot, eyePos)) {
                knownSolid.add(target)
                pending[target] = now
                lastPlaceTime = now
                if (silentSwitch && originalSlot in 0..8 && currentSlot != originalSlot) {
                    sendEquip(originalSlot)
                }
                return // one placement per tick
            }
        }
    }

    /** Walls with one door gap, then the roof. Floor is the ground already under you. */
    private fun buildPlan(bx: Int, by: Int, bz: Int): List<Vector3i> {
        val cells = ArrayList<Vector3i>()
        val half = size / 2
        val minX = bx - half
        val maxX = bx - half + size - 1
        val minZ = bz - half
        val maxZ = bz - half + size - 1

        // The gap is the middle cell of the chosen side.
        val gapX = when (door) { Door.EAST -> maxX; Door.WEST -> minX; else -> bx }
        val gapZ = when (door) { Door.NORTH -> minZ; Door.SOUTH -> maxZ; else -> bz }

        for (h in 0 until height) {
            val y = by + h
            for (x in minX..maxX) for (z in minZ..maxZ) {
                val onWall = x == minX || x == maxX || z == minZ || z == maxZ
                if (!onWall) continue
                if (x == gapX && z == gapZ && h < 2) continue // door: two blocks tall
                cells.add(Vector3i.from(x, y, z))
            }
        }
        if (roof) {
            val roofY = by + height
            for (x in minX..maxX) for (z in minZ..maxZ) cells.add(Vector3i.from(x, roofY, z))
        }
        return cells
    }

    private fun withinReach(target: Vector3i, feet: Vector3f): Boolean {
        val dx = target.x + 0.5f - feet.x
        val dy = target.y + 0.5f - feet.y
        val dz = target.z + 0.5f - feet.z
        return sqrt(dx * dx + dy * dy + dz * dz) <= reachDistance
    }

    private fun onServerBlockUpdate(packet: UpdateBlockPacket) {
        val pos = packet.blockPosition ?: return
        if (pending.remove(pos) == null) return
        val definition = packet.definition ?: return
        if (definition.toString().lowercase().contains("air")) knownSolid.remove(pos)
    }

    private fun findSupport(target: Vector3i): Pair<Vector3i, Int>? {
        for ((dx, dy, dz, face) in NEIGHBOURS) {
            val n = Vector3i.from(target.x + dx, target.y + dy, target.z + dz)
            if (n in knownSolid) return n to face
        }
        return null
    }

    private fun pickSlot(): Int? {
        val inv = session.localPlayer.inventory
        val slots = (0..8).filter { isPlaceable(inv.content[it]) }
        if (slots.isEmpty()) return null
        return if (currentSlot in slots) currentSlot else slots.first()
    }

    private fun isPlaceable(item: ItemData): Boolean =
        !item.isNull && item.count > 0 && item.blockDefinition != null

    private fun placeBlock(support: Vector3i, face: Int, slot: Int, playerPos: Vector3f): Boolean {
        val item = session.localPlayer.inventory.content[slot]
        if (!isPlaceable(item)) return false
        if (slot != currentSlot) sendEquip(slot)

        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 0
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
        private val NEIGHBOURS = listOf(
            Neighbour(0, -1, 0, 1),
            Neighbour(1, 0, 0, 4),
            Neighbour(-1, 0, 0, 5),
            Neighbour(0, 0, 1, 2),
            Neighbour(0, 0, -1, 3),
        )
    }
}
