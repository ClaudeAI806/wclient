package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.ActionBarManager
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector2f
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Scaffold with the option list of the Solstice 26.60 Scaffold.
 *
 * Option names and modes come from that client, the behaviour is our own implementation.
 *
 * How it knows what is solid: the relay has no world data, so it remembers
 *  - the tile you stand on (only when your whole hitbox is over that tile),
 *  - every block it placed,
 *  - every block the server confirms with UpdateBlockPacket (air removes it again).
 * A new block is always placed against one of those blocks.
 *
 * PLACEMENT
 *  placement        NORMAL = under your feet, EXTEND = also `extend` tiles in your moving direction,
 *                   BACKWARDS = `extend` tiles behind you (bridging while walking backwards).
 *  extend           how many tiles for EXTEND / BACKWARDS.
 *  range            maximum distance to a block that is placed.
 *  places           blocks per tick; randomize_places + places_range randomize it (places +- range).
 *  diagonal_bypass  when walking diagonally, fill the two side tiles before the corner tile.
 *  avoid_underplace never place blocks that lie more than one block below your feet.
 *  lock_y           keep the bridge at the height you started on while you jump.
 *  click_position   CENTER, RANDOM (anywhere on the face) or BEDROCK (like a real touch: 0.15..0.85).
 *
 * TIMING
 *  place_delay      wait place_delay_ms between blocks; alt_delay_ms is used instead when the block
 *                   is placed against the same face as the last one.
 *  first_event      wait a random 60 to 140 ms before the first block of a new bridge.
 *
 * ROTATION
 *  flick_mode       NONE (never touch the view), NORMAL (look down every tick),
 *                   FLICK (look down only on the tick that places a block).
 *
 * BLOCKS
 *  switch_prio      FIRST = first block stack in the hotbar, HIGHEST = largest stack.
 *  switch_mode      NORMAL = really switch slot, FAKE = silent switch (back to your item afterwards).
 *  hotbar_only      blocks always come from the hotbar (inventory slots cannot be equipped from here).
 *
 * TOWER (hold jump)
 *  tower_mode       OFF, NORMAL (block under your feet while rising), FAKE (also places one block
 *                   ahead of time, as soon as you leave the ground).
 *  tower_speed      multiplier on the place rate while towering.
 *  allow_movement   off = sideways input is removed while towering.
 *  fall_distance_check  tower only when you are not already falling.
 *
 * CLUTCH (saving yourself in the air)
 *  clutch_fall_dist fall distance at which clutching starts, clutch_places blocks per tick,
 *  fast_clutch      ignores the place delay while clutching.
 *
 * HUD
 *  hud, hud_style (SIMPLE, AEOLUS), bold_counter: block counter in the action bar.
 *
 * Accepted but without an effect here: tower_timer (game timer), background_blur,
 * vertical_offset (screen drawing).
 */
class ScaffoldModule : Module("scaffold", ModuleCategory.Motion) {

    enum class Placement { NORMAL, EXTEND, BACKWARDS }
    enum class FlickMode { NONE, NORMAL, FLICK }
    enum class SwitchPrio { FIRST, HIGHEST }
    enum class SwitchMode { NORMAL, FAKE }
    enum class TowerMode { OFF, NORMAL, FAKE }
    enum class ClickPosition { CENTER, RANDOM, BEDROCK }
    enum class HudStyle { SIMPLE, AEOLUS }

    // placement
    private val placement by enumValue("placement", Placement.NORMAL, Placement::class.java)
    private val extend by intValue("extend", 2, 0..4)
    private val rangeValue by floatValue("range", 4.5f, 1f..6f)
    private val places by intValue("places", 1, 1..4)
    private val randomizePlaces by boolValue("randomize_places", false)
    private val placesRange by intValue("places_range", 1, 0..3)
    private val diagonalBypass by boolValue("diagonal_bypass", true)
    private val avoidUnderplace by boolValue("avoid_underplace", true)
    private val lockY by boolValue("lock_y", true)
    private val clickPosition by enumValue("click_position", ClickPosition.CENTER, ClickPosition::class.java)

    // timing
    private val placeDelay by boolValue("place_delay", true)
    private val placeDelayMs by intValue("place_delay_ms", 40, 0..300)
    private val altDelayMs by intValue("alt_delay_ms", 60, 0..300)
    private val firstEvent by boolValue("first_event", false)

    // rotation
    private val flickMode by enumValue("flick_mode", FlickMode.NORMAL, FlickMode::class.java)

    // blocks
    private val switchPrio by enumValue("switch_prio", SwitchPrio.FIRST, SwitchPrio::class.java)
    private val switchMode by enumValue("switch_mode", SwitchMode.FAKE, SwitchMode::class.java)
    private val hotbarOnly by boolValue("hotbar_only", true)

    // tower
    private val towerMode by enumValue("tower_mode", TowerMode.OFF, TowerMode::class.java)
    private val towerSpeed by floatValue("tower_speed", 1f, 0.5f..2f)
    private val towerTimer by floatValue("tower_timer", 1f, 0.5f..2f)
    private val allowMovement by boolValue("allow_movement", true)
    private val fallDistanceCheck by boolValue("fall_distance_check", true)

    // clutch
    private val clutchFallDist by floatValue("clutch_fall_dist", 3f, 1f..10f)
    private val clutchPlaces by intValue("clutch_places", 2, 1..4)
    private val fastClutch by boolValue("fast_clutch", true)

    // hud
    private val hud by boolValue("hud", false)
    private val hudStyle by enumValue("hud_style", HudStyle.SIMPLE, HudStyle::class.java)
    private val boldCounter by boolValue("bold_counter", false)
    private val backgroundBlur by boolValue("background_blur", false)
    private val verticalOffset by floatValue("vertical_offset", 0f, -100f..100f)

    private val solid = HashSet<Vector3i>()
    private val pending = HashMap<Vector3i, Long>()
    private var lockedY: Int? = null
    private var lastPlace = 0L
    private var lastFace = -1
    private var lastGroundFeetY = Float.NaN
    private var rotateIndex = 0
    private var serverSlot = -1
    private var bridgeStart = 0L
    private var firstEventWait = 0L
    private var lastHudTime = 0L
    private var hudShown = false

    override val suffix: String?
        get() = placement.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onEnabled() {
        super.onEnabled()
        reset()
        if (isSessionCreated) serverSlot = session.localPlayer.inventory.heldItemSlot
    }

    override fun onDisabled() {
        super.onDisabled()
        restoreSlot()
        reset()
        clearHud()
    }

    override fun onDisconnect(reason: String) {
        reset()
    }

    private fun reset() {
        solid.clear()
        pending.clear()
        lockedY = null
        lastFace = -1
        lastGroundFeetY = Float.NaN
        rotateIndex = 0
        bridgeStart = 0L
    }

    private fun clearHud() {
        if (!hudShown) return
        hudShown = false
        ActionBarManager.removeModule("scaffold")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packets -------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        when (val packet = interceptablePacket.packet) {
            is UpdateBlockPacket -> learnFromServer(packet)
            is PlayerAuthInputPacket -> {
                try {
                    onInput(packet)
                } catch (t: Throwable) {
                    // A scaffold problem must never close the connection.
                }
            }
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
        val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)
        val jumpHeld = packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)

        if (onGround) {
            lastGroundFeetY = feetY
            // Learn the block we stand on, but only when the 0.6 wide hitbox is fully above it.
            val fx = feetX - floor(feetX)
            val fz = feetZ - floor(feetZ)
            if ((fx in 0.3f..0.7f && fz in 0.3f..0.7f) || solid.isEmpty()) {
                solid.add(Vector3i.from(tileX, groundY, tileZ))
                lockedY = groundY
            }
        }
        if (solid.size > 2048) solid.clear()
        pending.entries.removeAll { now - it.value > PENDING_MS }

        val fallen = if (!onGround && !lastGroundFeetY.isNaN()) lastGroundFeetY - feetY else 0f
        val clutching = !onGround && fallen >= clutchFallDist
        val towering = towerMode != TowerMode.OFF && jumpHeld &&
                !(fallDistanceCheck && fallen > TOWER_MAX_FALL)

        if (towering && !allowMovement) stopMovement(packet)
        if (hud) updateHud(now) else clearHud()

        // Height of the blocks we place.
        val level = when {
            clutching || towering || !lockY -> groundY
            else -> lockedY ?: groundY
        }

        // How many blocks this tick, and is the delay satisfied?
        var count = if (clutching) clutchPlaces else places
        if (randomizePlaces && !clutching) {
            count = Random.nextInt((places - placesRange).coerceAtLeast(1), places + placesRange + 1)
        }
        if (!delayElapsed(now, towering, clutching)) return

        val moving = movementStep(packet)
        val targets = buildTargets(tileX, level, tileZ, moving, towering, clutching, groundY, feetY, now)

        var placed = 0
        for (target in targets) {
            if (placed >= count) break
            if (target in solid || target in pending) continue
            if (avoidUnderplace && target.y < groundY - 1) continue
            if (distance(target, feetX, feetY, feetZ) > rangeValue) continue
            val support = findSupport(target) ?: continue
            val slot = pickSlot() ?: break

            if (flickMode != FlickMode.NONE) {
                val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
                packet.rotation = Vector3f.from(ROTATION_PITCH, yaw, yaw)
            }
            if (place(support.first, support.second, slot, Vector3f.from(eye.x, eye.y, eye.z))) {
                solid.add(target)
                pending[target] = now
                lastFace = support.second
                placed++
            }
        }

        if (placed > 0) {
            lastPlace = now
            if (switchMode == SwitchMode.FAKE) restoreSlot()
        } else if (flickMode == FlickMode.NORMAL && targets.isNotEmpty()) {
            // Keep looking down while bridging even on ticks without a block.
            val yaw = packet.rotation?.y ?: session.localPlayer.rotationYaw
            packet.rotation = Vector3f.from(ROTATION_PITCH, yaw, yaw)
        }
    }

    // ---- timing --------------------------------------------------------------------------

    private fun delayElapsed(now: Long, towering: Boolean, clutching: Boolean): Boolean {
        if (clutching && fastClutch) return true

        // New bridge: optional random pause before the very first block.
        if (firstEvent) {
            if (now - lastPlace > BRIDGE_IDLE_MS) {
                bridgeStart = now
                firstEventWait = Random.nextLong(60L, 141L)
            }
            if (now - bridgeStart < firstEventWait) return false
        }

        if (!placeDelay) return true
        var wait = (if (lastFace != -1 && sameFaceLikely()) altDelayMs else placeDelayMs).toFloat()
        if (towering) wait /= towerSpeed
        return now - lastPlace >= wait
    }

    /** Placing again against the face we used last (bridging in a straight line). */
    private fun sameFaceLikely() = lastFace in 2..5

    // ---- targets -------------------------------------------------------------------------

    /** (stepX, stepZ, diagonal) of the movement, (0,0,false) when standing still. */
    private fun movementStep(packet: PlayerAuthInputPacket): Triple<Int, Int, Boolean> {
        val d = packet.delta ?: return Triple(0, 0, false)
        val ax = abs(d.x)
        val az = abs(d.z)
        if (ax < 0.01f && az < 0.01f) return Triple(0, 0, false)
        val sx = if (ax > 0.01f) (if (d.x > 0) 1 else -1) else 0
        val sz = if (az > 0.01f) (if (d.z > 0) 1 else -1) else 0
        val diagonal = min(ax, az) > 0.4f * max(ax, az)
        return if (diagonal) Triple(sx, sz, true)
        else if (ax >= az) Triple(sx, 0, false) else Triple(0, sz, false)
    }

    private fun buildTargets(
        tileX: Int, level: Int, tileZ: Int,
        moving: Triple<Int, Int, Boolean>,
        towering: Boolean, clutching: Boolean,
        groundY: Int, feetY: Float, now: Long
    ): List<Vector3i> {
        val (stepX, stepZ, diagonal) = moving
        val out = ArrayList<Vector3i>()
        out += Vector3i.from(tileX, level, tileZ)

        if (towering && towerMode == TowerMode.FAKE && feetY - groundY > 1.2f) {
            // FAKE tower: already queue the block that will be needed next.
            out += Vector3i.from(tileX, groundY + 1, tileZ)
        }

        if (stepX != 0 || stepZ != 0) {
            val dirX = if (placement == Placement.BACKWARDS) -stepX else stepX
            val dirZ = if (placement == Placement.BACKWARDS) -stepZ else stepZ
            if (diagonal && diagonalBypass) {
                out += Vector3i.from(tileX + dirX, level, tileZ)
                out += Vector3i.from(tileX, level, tileZ + dirZ)
            }
            if (placement != Placement.NORMAL) {
                for (i in 1..extend) out += Vector3i.from(tileX + dirX * i, level, tileZ + dirZ * i)
            }
        }

        // Side tiles: they give the main tile a support on the next tick (diagonal gaps).
        out += Vector3i.from(tileX + 1, level, tileZ)
        out += Vector3i.from(tileX - 1, level, tileZ)
        out += Vector3i.from(tileX, level, tileZ + 1)
        out += Vector3i.from(tileX, level, tileZ - 1)

        if (clutching) {
            for (dx in -2..2) for (dz in -2..2) {
                if (abs(dx) + abs(dz) > 1) out += Vector3i.from(tileX + dx, level, tileZ + dz)
            }
        }
        return out
    }

    private fun distance(t: Vector3i, x: Float, y: Float, z: Float): Float {
        val dx = t.x + 0.5f - x
        val dy = t.y + 0.5f - y
        val dz = t.z + 0.5f - z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun stopMovement(packet: PlayerAuthInputPacket) {
        packet.motion = Vector2f.ZERO
        packet.rawMoveVector = Vector2f.ZERO
        packet.analogMoveVector = Vector2f.ZERO
        packet.inputData.remove(PlayerAuthInputData.UP)
        packet.inputData.remove(PlayerAuthInputData.DOWN)
        packet.inputData.remove(PlayerAuthInputData.LEFT)
        packet.inputData.remove(PlayerAuthInputData.RIGHT)
        packet.inputData.remove(PlayerAuthInputData.UP_LEFT)
        packet.inputData.remove(PlayerAuthInputData.UP_RIGHT)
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
        return when (switchPrio) {
            SwitchPrio.FIRST -> slots.first()
            SwitchPrio.HIGHEST -> slots.maxByOrNull { inv.content[it].count }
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

    /** Where on the clicked face the click lands (0..1 on each axis). */
    private fun clickOffset(face: Int): Vector3f {
        fun spread(): Float = when (clickPosition) {
            ClickPosition.CENTER -> 0.5f
            ClickPosition.RANDOM -> Random.nextFloat()
            ClickPosition.BEDROCK -> 0.15f + Random.nextFloat() * 0.7f
        }
        return when (face) {
            0 -> Vector3f.from(spread(), 0f, spread())
            1 -> Vector3f.from(spread(), 1f, spread())
            2 -> Vector3f.from(spread(), spread(), 0f)
            3 -> Vector3f.from(spread(), spread(), 1f)
            4 -> Vector3f.from(0f, spread(), spread())
            else -> Vector3f.from(1f, spread(), spread())
        }
    }

    // ---- hud -----------------------------------------------------------------------------

    private fun updateHud(now: Long) {
        if (now - lastHudTime < 300L) return
        lastHudTime = now
        val inv = session.localPlayer.inventory
        val total = blockSlots().sumOf { inv.content[it].count }
        val bold = if (boldCounter) "§l" else ""
        val text = when (hudStyle) {
            HudStyle.SIMPLE -> "§bBlocks: §f$bold$total"
            HudStyle.AEOLUS -> {
                val color = if (total > 32) "§a" else if (total > 10) "§e" else "§c"
                "$color$bold$total §7blocks left"
            }
        }
        hudShown = true
        ActionBarManager.updateModule("scaffold", text)
        ActionBarManager.display(session)
    }

    private data class Neighbour(val dx: Int, val dy: Int, val dz: Int, val face: Int)

    companion object {
        private const val EYE_HEIGHT = 1.62f
        private const val ROTATION_PITCH = 80f
        private const val PENDING_MS = 1500L
        private const val TOWER_MAX_FALL = 1.5f
        private const val BRIDGE_IDLE_MS = 600L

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
