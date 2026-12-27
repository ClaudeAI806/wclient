package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.math.vector.Vector3i
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class ScaffoldModule : Module("scaffold", ModuleCategory.World) {

    // Core modes & placement
    private val mode by enumValue("mode", ScaffoldMode.NORMAL, ScaffoldMode::class.java)
    private val placePattern by enumValue("place_pattern", PlacePattern.NORMAL, PlacePattern::class.java)
    private val delayMs by intValue("delay_ms", 45, 0..250)
    private val delayJitterMs by intValue("delay_jitter_ms", 15, 0..80)
    private val expandBlocks by intValue("expand_blocks", 1, 1..4)
    private val yOffset by intValue("y_offset", -1, -2..0)
    private val clickJitter by boolValue("click_jitter", true)
    private val swing by boolValue("swing", true)

    // Rotation & linger
    private val rotate by boolValue("rotate", true)
    private val rotationMode by enumValue("rotation_mode", RotationMode.SMOOTH, RotationMode::class.java)
    private val rotationSpeed by floatValue("rotation_speed", 60f, 5f..180f)
    private val rotationLingerMs by intValue("rotation_linger_ms", 250, 0..1200)
    private val rotationJitter by floatValue("rotation_jitter", 0.4f, 0f..5f)
    private val gcdFix by boolValue("gcd_fix", true)

    // Hotbar & inventory
    private val autoSelect by boolValue("auto_select", true)
    private val switchBack by boolValue("switch_back", false)

    // Movement & tower
    private val towerMode by enumValue("tower_mode", TowerMode.MOTION, TowerMode::class.java)
    private val towerBoost by floatValue("tower_boost", 0.42f, 0.35f..0.60f)
    private val sneakEdge by boolValue("sneak_edge", false)
    private val keepSprint by boolValue("keep_sprint", false)

    // Runtime state
    private var lastPlaceTime = 0L
    private var nextDelay = 45L
    private var placeCounter = 0
    private var wavePhase = 0.0
    private var lastPlacePos: Vector3i? = null
    private var keepYLevel: Int? = null
    private var previousSlot: Int? = null

    // Rotation state
    private var currentAim: Vector3f? = null
    private var lastTargetAim: Vector3f? = null
    private var lastAimTime = 0L

    override fun onEnabled() {
        super.onEnabled()
        resetState()
    }

    override fun onDisabled() {
        super.onDisabled()
        restorePreviousSlotIfNeeded()
        resetState()
    }

    override fun onDisconnect(reason: String) {
        resetState()
    }

    private fun resetState() {
        lastPlaceTime = 0L
        nextDelay = delayMs.toLong()
        placeCounter = 0
        wavePhase = 0.0
        lastPlacePos = null
        keepYLevel = null
        previousSlot = null
        currentAim = null
        lastTargetAim = null
        lastAimTime = 0L
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val now = System.currentTimeMillis()
            val player = session.localPlayer
            val pos = packet.position ?: player.vec3Position
            val rot = packet.rotation ?: player.vec3Rotation
            val moveVec = packet.delta

            if (keepYLevel == null) {
                keepYLevel = floor(pos.y).toInt() + yOffset
            }

            if (keepSprint && packet.inputData.contains(PlayerAuthInputData.STOP_SPRINTING)) {
                packet.inputData.remove(PlayerAuthInputData.STOP_SPRINTING)
            }

            // Hold linger rotation between placements
            if (rotate && rotationMode != RotationMode.NONE && lastTargetAim != null &&
                now - lastAimTime <= rotationLingerMs
            ) {
                val stepped = stepRotation(rot, lastTargetAim!!)
                currentAim = stepped
                packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
            } else if (now - lastAimTime > rotationLingerMs) {
                currentAim = null
                lastTargetAim = null
            }

            val isJumping = packet.inputData.contains(PlayerAuthInputData.JUMPING) ||
                    packet.inputData.contains(PlayerAuthInputData.START_JUMPING)

            // Handle Tower movement boost while jumping
            if (mode == ScaffoldMode.TOWER && isJumping) {
                handleTowerMotion(packet)
            }

            // Telly mode: brief jump trigger before placing while moving on ground
            if (mode == ScaffoldMode.TELLEY &&
                packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION) &&
                moveVec != null && (abs(moveVec.x) > 0.02f || abs(moveVec.z) > 0.02f)
            ) {
                packet.inputData.add(PlayerAuthInputData.START_JUMPING)
            }

            if (now - lastPlaceTime < nextDelay) return

            val slotAndItem = resolveBlockSlot() ?: return
            val targetBlock = computeTargetBlock(pos, rot, moveVec)
            val face = computeBestFace(pos, targetBlock, mode == ScaffoldMode.TOWER && isJumping)

            // Avoid double-placing the exact same coordinate back-to-back within one cycle
            if (targetBlock == lastPlacePos && now - lastPlaceTime < (nextDelay + 35L)) return

            if (sneakEdge) {
                packet.inputData.add(PlayerAuthInputData.SNEAKING)
            }

            val aim = computeAimRotation(rot, moveVec, isJumping)
            if (rotate && rotationMode != RotationMode.NONE) {
                lastTargetAim = aim
                lastAimTime = now
                val stepped = stepRotation(rot, aim)
                currentAim = stepped
                packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
            }

            val originalSlot = player.inventory.heldItemSlot.coerceIn(0, 8)
            val switched = slotAndItem.first != originalSlot
            if (switched) {
                if (previousSlot == null) previousSlot = originalSlot
                selectHotbarSlot(slotAndItem.first, slotAndItem.second)
            }

            placeBlockAt(
                blockPos = targetBlock,
                blockFace = face,
                hotbarSlot = slotAndItem.first,
                itemInHand = slotAndItem.second,
                playerPos = pos
            )

            if (switched && switchBack) {
                val restoreSlot = previousSlot ?: originalSlot
                val restoreItem = player.inventory.content.getOrNull(restoreSlot) ?: ItemData.AIR
                selectHotbarSlot(restoreSlot, restoreItem)
                previousSlot = null
            }

            lastPlaceTime = now
            lastPlacePos = targetBlock
            nextDelay = computeNextDelay()
        } catch (_: Throwable) {
            // Guard against transient packet/inventory states during world transitions
        }
    }

    private fun handleTowerMotion(packet: PlayerAuthInputPacket) {
        val player = session.localPlayer
        when (towerMode) {
            TowerMode.MOTION -> {
                val motionPacket = SetEntityMotionPacket().apply {
                    runtimeEntityId = player.runtimeEntityId
                    motion = Vector3f.from(player.motionX * 0.2f, towerBoost, player.motionZ * 0.2f)
                }
                session.clientBound(motionPacket)
            }
            TowerMode.JUMP -> {
                packet.inputData.add(PlayerAuthInputData.START_JUMPING)
            }
            TowerMode.SLOW -> {
                val motionPacket = SetEntityMotionPacket().apply {
                    runtimeEntityId = player.runtimeEntityId
                    motion = Vector3f.from(player.motionX * 0.1f, (towerBoost * 0.85f).coerceAtLeast(0.32f), player.motionZ * 0.1f)
                }
                session.clientBound(motionPacket)
            }
        }
    }

    private fun computeNextDelay(): Long {
        val base = delayMs.coerceAtLeast(0)
        val jitter = delayJitterMs.coerceAtLeast(0)
        placeCounter++

        return when (placePattern) {
            PlacePattern.NORMAL -> {
                val j = if (jitter > 0) Random.nextInt(-jitter, jitter + 1) else 0
                (base + j).toLong().coerceAtLeast(0L)
            }
            PlacePattern.RANDOM -> {
                val hi = (base + jitter).coerceAtLeast(base + 1)
                val lo = (base - jitter).coerceAtLeast(0)
                Random.nextInt(lo, hi + 1).toLong()
            }
            PlacePattern.BURST -> {
                if (placeCounter % 4 == 0) {
                    (base + jitter + 35).toLong().coerceAtLeast(40L)
                } else {
                    (base / 2).toLong().coerceAtLeast(10L)
                }
            }
            PlacePattern.WAVE -> {
                wavePhase = (wavePhase + 0.45) % (Math.PI * 2)
                val t = sin(wavePhase) * 0.5 + 0.5
                ((base - jitter).coerceAtLeast(0) + (jitter * 2 * t)).toLong().coerceAtLeast(0L)
            }
        }
    }

    private fun computeTargetBlock(pos: Vector3f, rot: Vector3f, moveVec: Vector3f?): Vector3i {
        val baseY = when (mode) {
            ScaffoldMode.KEEP_Y -> keepYLevel ?: (floor(pos.y).toInt() + yOffset)
            ScaffoldMode.TOWER -> floor(pos.y).toInt() - 1
            ScaffoldMode.NORMAL, ScaffoldMode.EXPAND, ScaffoldMode.TELLEY, ScaffoldMode.DIAGONAL ->
                floor(pos.y).toInt() + yOffset
        }

        if (mode == ScaffoldMode.EXPAND && expandBlocks > 0) {
            val yawRad = Math.toRadians(rot.y.toDouble())
            val dirX = -sin(yawRad)
            val dirZ = cos(yawRad)
            val ex = floor(pos.x + dirX * expandBlocks).toInt()
            val ez = floor(pos.z + dirZ * expandBlocks).toInt()
            return Vector3i.from(ex, baseY, ez)
        }

        if (mode == ScaffoldMode.DIAGONAL && moveVec != null) {
            val len = kotlin.math.sqrt((moveVec.x * moveVec.x + moveVec.z * moveVec.z).toDouble())
            if (len > 0.02) {
                val dx = moveVec.x / len
                val dz = moveVec.z / len
                val ex = floor(pos.x + dx * 0.65).toInt()
                val ez = floor(pos.z + dz * 0.65).toInt()
                return Vector3i.from(ex, baseY, ez)
            }
        }

        return Vector3i.from(floor(pos.x).toInt(), baseY, floor(pos.z).toInt())
    }

    private fun computeBestFace(playerPos: Vector3f, targetBlock: Vector3i, towering: Boolean): Int {
        if (towering) return 1 // Top face
        val dx = playerPos.x - (targetBlock.x + 0.5f)
        val dz = playerPos.z - (targetBlock.z + 0.5f)
        return when {
            abs(dx) < 0.35f && abs(dz) < 0.35f -> 1 // Up
            abs(dx) > abs(dz) -> if (dx > 0f) 5 else 4 // East / West
            else -> if (dz > 0f) 3 else 2 // South / North
        }
    }

    private fun computeAimRotation(rot: Vector3f, moveVec: Vector3f?, isJumping: Boolean): Vector3f {
        val yaw = when {
            rotationMode == RotationMode.BACKWARD -> wrapAngle180(rot.y + 180f)
            moveVec != null && (abs(moveVec.x) > 0.02f || abs(moveVec.z) > 0.02f) -> {
                val moveYaw = Math.toDegrees(atan2(-moveVec.x.toDouble(), moveVec.z.toDouble())).toFloat()
                wrapAngle180(moveYaw + 180f)
            }
            else -> wrapAngle180(rot.y + 180f)
        }
        val pitch = when {
            mode == ScaffoldMode.TOWER && isJumping -> 89f
            mode == ScaffoldMode.TELLEY -> 81f
            else -> 78f
        }
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun stepRotation(fallback: Vector3f, target: Vector3f): Vector3f {
        val base = currentAim ?: fallback
        var nextYaw = target.y
        var nextPitch = target.x
        val maxStep = rotationSpeed.coerceIn(5f, 180f)

        when (rotationMode) {
            RotationMode.NONE -> return fallback
            RotationMode.SILENT, RotationMode.BACKWARD -> {
                // Direct silent aim
            }
            RotationMode.SMOOTH -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                nextYaw = base.y + (dy * 0.45f).coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + (dp * 0.45f).coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
            RotationMode.LINEAR -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                nextYaw = base.y + dy.coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + dp.coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
        }

        if (rotationJitter > 0f) {
            nextYaw += (Random.nextFloat() - 0.5f) * rotationJitter * 2f
            nextPitch = (nextPitch + (Random.nextFloat() - 0.5f) * rotationJitter * 2f).coerceIn(-90f, 90f)
        }

        if (gcdFix) {
            val gcd = 0.15f
            val dy = wrapAngle180(nextYaw - base.y)
            val dp = nextPitch - base.x
            nextYaw = base.y + (dy / gcd).roundToInt() * gcd
            nextPitch = (base.x + (dp / gcd).roundToInt() * gcd).coerceIn(-90f, 90f)
        }

        return Vector3f.from(nextPitch, nextYaw, 0f)
    }

    private fun resolveBlockSlot(): Pair<Int, ItemData>? {
        val inv = session.localPlayer.inventory
        val heldSlot = inv.heldItemSlot.coerceIn(0, 8)
        val heldItem = inv.hand
        if (isPlaceableItem(heldItem)) {
            return heldSlot to heldItem
        }
        if (!autoSelect) return null

        for (slot in 0..8) {
            val item = inv.content.getOrNull(slot) ?: continue
            if (isPlaceableItem(item)) {
                return slot to item
            }
        }
        return null
    }

    private fun restorePreviousSlotIfNeeded() {
        val slot = previousSlot ?: return
        if (!isSessionCreated) return
        try {
            val item = session.localPlayer.inventory.content.getOrNull(slot) ?: ItemData.AIR
            selectHotbarSlot(slot, item)
        } catch (_: Throwable) {}
    }

    private fun isPlaceableItem(item: ItemData): Boolean {
        if (item === ItemData.AIR) return false
        return item.count > 0
    }

    private fun selectHotbarSlot(slot: Int, item: ItemData) {
        val equip = MobEquipmentPacket().apply {
            runtimeEntityId = session.localPlayer.runtimeEntityId
            this.item = item
            inventorySlot = slot
            hotbarSlot = slot
            containerId = 0
        }
        session.serverBound(equip)
    }

    private fun placeBlockAt(
        blockPos: Vector3i,
        blockFace: Int,
        hotbarSlot: Int,
        itemInHand: ItemData,
        playerPos: Vector3f
    ) {
        val clickPos = if (clickJitter) {
            Vector3f.from(
                0.25f + Random.nextFloat() * 0.5f,
                if (blockFace == 1) 1.0f else 0.25f + Random.nextFloat() * 0.5f,
                0.25f + Random.nextFloat() * 0.5f
            )
        } else {
            Vector3f.from(0.5f, 1.0f, 0.5f)
        }

        val tx = InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 0
            this.blockPosition = blockPos
            this.blockFace = blockFace
            this.hotbarSlot = hotbarSlot
            this.itemInHand = itemInHand
            this.playerPosition = playerPos
            this.clickPosition = clickPos
        }
        session.serverBound(tx)

        if (swing) {
            val animate = AnimatePacket().apply {
                action = AnimatePacket.Action.SWING_ARM
                runtimeEntityId = session.localPlayer.runtimeEntityId
            }
            session.serverBound(animate)
            session.clientBound(animate)
        }
    }

    private fun wrapAngle180(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    enum class ScaffoldMode {
        NORMAL,
        EXPAND,
        TOWER,
        KEEP_Y,
        TELLEY,
        DIAGONAL
    }

    enum class PlacePattern {
        NORMAL,
        RANDOM,
        BURST,
        WAVE
    }

    enum class TowerMode {
        MOTION,
        JUMP,
        SLOW
    }

    enum class RotationMode {
        NONE,
        SILENT,
        SMOOTH,
        LINEAR,
        BACKWARD
    }
}