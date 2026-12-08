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
 * Auto Box (self protection).
 *
 * Builds a box of blocks around YOUR OWN player: the ring at feet and head height plus a roof.
 * It never targets other players. Blocks are placed one by one with the same rules as Scaffold:
 * a block needs a known solid neighbour, must be within reach, and the server decides the rest.
 *
 * Delay   : wait between placements (delay_ms), plus a random part (delay_jitter_ms).
 * CPS     : placements per second, random between cps_min and cps_max (overrides delay when set).
 * Rotation: NONE, NORMAL (always look down), SMART (look only when a block is placed).
 * Silent  : the block is switched on the server only; the hotbar on your screen does not change.
 */
class AutoBoxModule : Module("auto_box", ModuleCategory.World) {

    enum class RotationMode { NONE, NORMAL, SMART }

    private val roof by boolValue("roof", true)
    private val headRing by boolValue("head_ring", true)
    private val delayMs by intValue("delay_ms", 60, 0..500)
    private val delayJitterMs by intValue("delay_jitter_ms", 20, 0..200)
    private val useCps by boolValue("use_cps", false)
    private val cpsMin by intValue("cps_min", 10, 1..30)
    private val cpsMax by intValue("cps_max", 14, 1..30)
    private val rotation by enumValue("rotation", RotationMode.SMART, RotationMode::class.java)
    private val rotationPitch by intValue("rotation_pitch", 80, 30..90)
    private val reachDistance by floatValue("reach_distance", 4.5f, 1f..6f)
    private val silentSwitch by boolValue("silent_switch", true)
    private val swing by boolValue("swing", true)

    private val knownSolid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var originalSlot = -1
    private var currentSlot = -1
    private var lastPlaceTime = 0L
    private var nextDelay = 60L

    override fun onEnabled() {
        super.onEnabled()
        clearState()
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

        // Bedrock reports the eye position; the feet are EYE_HEIGHT below.
        val feetX = eye.x
        val feetY = eye.y - EYE_HEIGHT
        val feetZ = eye.z
        val tx = floor(feetX).toInt()
        val tz = floor(feetZ).toInt()
        val ty = floor(feetY + 0.01f).toInt()

        // The floor under you is assumed solid when you stand on the ground.
        if (onGround) {
            for (dx in -1..1) for (dz in -1..1) knownSolid.add(Vector3i.from(tx + dx, ty - 1, tz + dz))
        }
        if (knownSolid.size > 2048) knownSolid.clear()

        val now = System.currentTimeMillis()
        pending.entries.removeAll { now - it.value > PENDING_TIMEOUT_MS }

        val wait = if (useCps) {
            val low = minOf(cpsMin, cpsMax).coerceAtLeast(1)
            val high = maxOf(cpsMin, cpsMax).coerceAtLeast(low)
            1000L / Random.nextInt(low, high + 1)
        } else {
            delayMs + if (delayJitterMs > 0) Random.nextLong(0, delayJitterMs + 1L) else 0L
        }
        if (now - lastPlaceTime < wait) return

        val feet = Vector3f.from(feetX, feetY, feetZ)
        for (target in boxCells(tx, ty, tz)) {
            if (target in knownSolid || target in pending) continue
            if (!withinReach(target, feet)) continue
            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: return

            if (rotation == RotationMode.NORMAL || rotation == RotationMode.SMART) {
                val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
                packet.rotation = Vector3f.from(rotationPitch.toFloat(), yaw, yaw)
            }

            if (placeBlock(support.first, support.second, slot, feet)) {
                knownSolid.add(target)
                pending[target] = now
                lastPlaceTime = now
                if (silentSwitch && originalSlot in 0..8 && currentSlot != originalSlot) {
                    sendEquip(originalSlot)
                }
                return // one placement per tick, then wait for the delay
            }
        }
    }

    /** Cells around the player: the ring at feet height, the ring at head height, and the roof. */
    private fun boxCells(tx: Int, ty: Int, tz: Int): List<Vector3i> {
        val cells = ArrayList<Vector3i>()
        val ring = listOf(
            Vector3i.from(tx + 1, 0, tz), Vector3i.from(tx - 1, 0, tz),
            Vector3i.from(tx, 0, tz + 1), Vector3i.from(tx, 0, tz - 1),
            Vector3i.from(tx + 1, 0, tz + 1), Vector3i.from(tx - 1, 0, tz - 1),
            Vector3i.from(tx + 1, 0, tz - 1), Vector3i.from(tx - 1, 0, tz + 1),
        )
        for (c in ring) cells.add(Vector3i.from(c.x, ty, c.z))
        if (headRing) {
            for (c in ring) cells.add(Vector3i.from(c.x, ty + 1, c.z))
        }
        if (roof) cells.add(Vector3i.from(tx, ty + 2, tz))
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
