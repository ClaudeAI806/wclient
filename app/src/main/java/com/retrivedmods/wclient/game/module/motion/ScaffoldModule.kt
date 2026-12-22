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
import kotlin.math.abs
import kotlin.math.floor

/**
 * Scaffold v7 (short rewrite).
 *
 * Places blocks under you (and a few tiles ahead) while you walk, so you can bridge over gaps.
 *
 * How it knows what is solid: the game never tells us the world, so we remember
 *  - the tile we are standing on (only when the whole hitbox is over that one tile),
 *  - every block we placed,
 *  - every block the server confirms with UpdateBlockPacket (air removes it again).
 * A new block is always placed against one of those remembered blocks.
 *
 * Options
 *  block_mode    : KEEP_SLOT (use the first block stack), LARGEST_STACK or ROTATE (cycle stacks).
 *  rotation      : look down while placing (only the packet sent to the server is changed).
 *  delay_ms      : pause between two placements.
 *  expand        : also fill 0-4 tiles in the direction you are moving.
 *  save_y        : keep the bridge at one height while you jump.
 *  tower         : hold jump to build upwards.
 *  silent_switch : equip the block only on the server and switch back to your item afterwards.
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class BlockMode { KEEP_SLOT, LARGEST_STACK, ROTATE }

    private val blockMode by enumValue("block_mode", BlockMode.KEEP_SLOT, BlockMode::class.java)
    private val rotation by boolValue("rotation", true)
    private val delayMs by intValue("delay_ms", 40, 0..200)
    private val expand by intValue("expand", 0, 0..4)
    private val saveY by boolValue("save_y", true)
    private val tower by boolValue("tower", false)
    private val silentSwitch by boolValue("silent_switch", true)

    private val solid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var lockedY: Int? = null
    private var lastPlace = 0L
    private var rotateIndex = 0
    private var serverSlot = -1

    override val suffix: String?
        get() = blockMode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        reset()
        if (isSessionCreated) serverSlot = session.localPlayer.inventory.heldItemSlot
    }

    override fun onDisabled() {
        super.onDisabled()
        restoreSlot()
        reset()
    }

    override fun onDisconnect(reason: String) {
        reset()
    }

    private fun reset() {
        solid.clear()
        pending.clear()
        lockedY = null
        rotateIndex = 0
    }

    // ---- packets -------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet
        when (packet) {
            is UpdateBlockPacket -> learnFromServer(packet)
            is PlayerAuthInputPacket -> onInput(packet)
            else -> Unit
        }
    }

    private fun learnFromServer(packet: UpdateBlockPacket) {
        val pos = packet.blockPosition ?: return
        pending.remove(pos)
        val isAir = packet.definition?.toString()?.lowercase()?.contains("air") ?: return
        if (isAir) solid.remove(pos) else solid.add(pos)
    }

    private fun onInput(packet: PlayerAuthInputPacket) {
        val eye = packet.position ?: return
        val now = System.currentTimeMillis()

        val feetX = eye.x
        val feetY = eye.y - EYE_HEIGHT
        val feetZ = eye.z
        val tileX = floor(feetX).toInt()
        val tileZ = floor(feetZ).toInt()
        val groundY = floor(feetY - 0.01f).toInt()

        // Learn the block we stand on, but only when the hitbox (0.6 wide) is fully above it.
        if (packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)) {
            val fx = feetX - floor(feetX)
            val fz = feetZ - floor(feetZ)
            if ((fx in 0.3f..0.7f && fz in 0.3f..0.7f) || solid.isEmpty()) {
                solid.add(Vector3i.from(tileX, groundY, tileZ))
                lockedY = groundY
            }
        }
        if (solid.size > 2048) solid.clear()
        pending.entries.removeAll { now - it.value > PENDING_MS }

        if (now - lastPlace < delayMs) return

        val towering = tower && packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)
        val level = if (saveY && !towering) (lockedY ?: groundY) else groundY
        val (stepX, stepZ) = moveStep(packet)

        val targets = ArrayList<Vector3i>()
        targets += Vector3i.from(tileX, level, tileZ)
        if (stepX != 0 || stepZ != 0) {
            for (i in 1..expand) targets += Vector3i.from(tileX + stepX * i, level, tileZ + stepZ * i)
        }
        // Side tiles help to reach diagonal gaps: the next tick the main tile then has support.
        targets += Vector3i.from(tileX + 1, level, tileZ)
        targets += Vector3i.from(tileX - 1, level, tileZ)
        targets += Vector3i.from(tileX, level, tileZ + 1)
        targets += Vector3i.from(tileX, level, tileZ - 1)

        for (target in targets) {
            if (target in solid || target in pending) continue
            if (distance(target, feetX, feetY, feetZ) > REACH) continue
            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: return

            if (rotation) {
                val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
                packet.rotation = Vector3f.from(ROTATION_PITCH, yaw, yaw)
            }
            if (place(support.first, support.second, slot, Vector3f.from(eye.x, eye.y, eye.z))) {
                solid.add(target)
                pending[target] = now
                lastPlace = now
                if (silentSwitch) restoreSlot()
            }
            return // one block per tick keeps the server happy
        }
    }

    /** Unit step on the dominant horizontal axis of the movement, (0, 0) when standing still. */
    private fun moveStep(packet: PlayerAuthInputPacket): Pair<Int, Int> {
        val d = packet.delta ?: return 0 to 0
        if (abs(d.x) < 0.01f && abs(d.z) < 0.01f) return 0 to 0
        return if (abs(d.x) >= abs(d.z)) (if (d.x > 0) 1 else -1) to 0 else 0 to (if (d.z > 0) 1 else -1)
    }

    private fun distance(t: Vector3i, x: Float, y: Float, z: Float): Float {
        val dx = t.x + 0.5f - x
        val dy = t.y + 0.5f - y
        val dz = t.z + 0.5f - z
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }

    // ---- support / slots -----------------------------------------------------------------

    /** (support block, face to click) for a remembered solid neighbour of [target]. */
    private fun findSupport(target: Vector3i): Pair<Vector3i, Int>? {
        for ((dx, dy, dz, face) in NEIGHBOURS) {
            val n = Vector3i.from(target.x + dx, target.y + dy, target.z + dz)
            if (n in solid) return n to face
        }
        return null
    }

    private fun blockSlots(): List<Int> {
        val inv = session.localPlayer.inventory
        return (0..8).filter { isBlock(inv.content[it]) }
    }

    private fun pickSlot(): Int? {
        val slots = blockSlots()
        if (slots.isEmpty()) return null
        val inv = session.localPlayer.inventory
        return when (blockMode) {
            BlockMode.KEEP_SLOT -> slots.first()
            BlockMode.LARGEST_STACK -> slots.maxByOrNull { inv.content[it].count }
            BlockMode.ROTATE -> slots[(rotateIndex++) % slots.size]
        }
    }

    private fun isBlock(item: ItemData): Boolean =
        !item.isNull && item.count > 0 && item.blockDefinition != null

    // ---- sending -------------------------------------------------------------------------

    private fun place(support: Vector3i, face: Int, slot: Int, playerPos: Vector3f): Boolean {
        val item = session.localPlayer.inventory.content[slot]
        if (!isBlock(item)) return false

        if (slot != serverSlot) equip(slot)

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
        session.localPlayer.swing()
        return true
    }

    private fun equip(slot: Int) {
        val item = session.localPlayer.inventory.content[slot]
        session.serverBound(MobEquipmentPacket().apply {
            runtimeEntityId = session.localPlayer.runtimeEntityId
            this.item = item
            inventorySlot = slot
            hotbarSlot = slot
            containerId = 0
        })
        serverSlot = slot
    }

    /** Put the server back on the slot the player really holds. */
    private fun restoreSlot() {
        if (!isSessionCreated) return
        val held = session.localPlayer.inventory.heldItemSlot
        if (held in 0..8 && serverSlot != held) equip(held)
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
        private const val REACH = 4.5f
        private const val ROTATION_PITCH = 80f
        private const val PENDING_MS = 1500L

        // neighbour offset (from target) -> face to click on that neighbour
        private val NEIGHBOURS = listOf(
            Neighbour(0, -1, 0, 1),
            Neighbour(1, 0, 0, 4),
            Neighbour(-1, 0, 0, 5),
            Neighbour(0, 0, 1, 2),
            Neighbour(0, 0, -1, 3),
        )
    }
}
