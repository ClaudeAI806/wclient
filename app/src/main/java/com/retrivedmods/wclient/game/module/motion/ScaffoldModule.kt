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
import kotlin.math.sqrt
import kotlin.random.Random

class ScaffoldModule : Module("scaffold", ModuleCategory.World) {

    // Core modes & placement
    private val mode by enumValue("mode", ScaffoldMode.NORMAL, ScaffoldMode::class.java)
    private val placePattern by enumValue("place_pattern", PlacePattern.HUMAN, PlacePattern::class.java)
    private val delayMs by intValue("delay_ms", 42, 0..250)
    private val delayJitterMs by intValue("delay_jitter_ms", 14, 0..80)
    private val expandBlocks by intValue("expand_blocks", 1, 1..4)
    private val predictMove by boolValue("predict_move", true)
    private val predictFactor by floatValue("predict_factor", 0.35f, 0.0f..1.0f)
    private val yOffset by intValue("y_offset", -1, -2..0)
    private val clickJitter by boolValue("click_jitter", true)
    private val swing by boolValue("swing", true)
    private val stopInContainer by boolValue("stop_in_inventory", true)

    // Rotation & linger (Bedrock/PE friendly)
    private val rotate by boolValue("rotate", true)
    private val rotationMode by enumValue("rotation_mode", RotationMode.HUMAN, RotationMode::class.java)
    private val exactFaceAim by boolValue("exact_face_aim", true)
    private val rotationSpeed by floatValue("rotation_speed", 55f, 5f..180f)
    private val rotationLingerMs by intValue("rotation_linger_ms", 280, 0..1200)
    private val rotationJitter by floatValue("rotation_jitter", 0.35f, 0f..4f)
    private val gcdFix by boolValue("gcd_fix", false)

    // Hotbar & block selection
    private val autoSelect by boolValue("auto_select", true)
    private val largestStack by boolValue("largest_stack", true)
    private val filterNonBlocks by boolValue("filter_non_blocks", true)
    private val switchBack by boolValue("switch_back", false)

    // Movement & tower
    private val towerMode by enumValue("tower_mode", TowerMode.MOTION, TowerMode::class.java)
    private val towerBoost by floatValue("tower_boost", 0.42f, 0.32f..0.60f)
    private val sneakEdge by boolValue("sneak_edge", false)
    private val keepSprint by boolValue("keep_sprint", false)
    private val safeWalk by boolValue("safe_walk", false)

    // Bedrock eye height
    private val eyeHeight = 1.62f

    // Runtime state
    private var lastPlaceTime = 0L
    private var nextDelay = 42L
    private var placeCounter = 0
    private var wavePhase = 0.0
    private var keepYLevel: Int? = null
    private var previousSlot: Int? = null
    private var activeSlot: Int? = null

    // Anti-duplicate recent placement cache (pos -> timestamp)
    private val recentPlaces = LinkedHashMap<Vector3i, Long>()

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
        keepYLevel = null
        previousSlot = null
        activeSlot = null
        recentPlaces.clear()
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

            if (stopInContainer && player.openContainer != null) {
                return
            }

            val pos = packet.position ?: player.vec3Position
            val rot = packet.rotation ?: player.vec3Rotation
            val moveVec = packet.delta

            if (keepYLevel == null) {
                keepYLevel = floor(pos.y).toInt() + yOffset
            }

            if (keepSprint && packet.inputData.contains(PlayerAuthInputData.STOP_SPRINTING)) {
                packet.inputData.remove(PlayerAuthInputData.STOP_SPRINTING)
            }

            // Hold smooth linger rotation between block placements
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
            val isMoving = moveVec != null && (abs(moveVec.x) > 0.015f || abs(moveVec.z) > 0.015f)

            // Safe walk helper: subtle sneak when approaching block edges while moving on ground
            if (safeWalk && isMoving && packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)) {
                val fx = pos.x - floor(pos.x)
                val fz = pos.z - floor(pos.z)
                if (fx < 0.22f || fx > 0.78f || fz < 0.22f || fz > 0.78f) {
                    packet.inputData.add(PlayerAuthInputData.SNEAKING)
                }
            }

            // Tower boost while jumping
            if (mode == ScaffoldMode.TOWER && isJumping) {
                handleTowerMotion(packet)
            }

            // Telly mode: brief jump trigger while moving on ground
            if (mode == ScaffoldMode.TELLEY &&
                packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION) &&
                isMoving
            ) {
                packet.inputData.add(PlayerAuthInputData.START_JUMPING)
            }

            if (now - lastPlaceTime < nextDelay) return

            val slotAndItem = resolveBlockSlot() ?: return
            val targetBlock = computeTargetBlock(pos, rot, moveVec)

            // Avoid spamming the exact same coordinate before the server updates
            pruneRecentPlaces(now)
            val lastSame = recentPlaces[targetBlock]
            if (lastSame != null && now - lastSame < (nextDelay + 55L).coerceAtLeast(85L)) {
                return
            }

            val isTowering = mode == ScaffoldMode.TOWER && isJumping
            val face = computeBestFace(pos, targetBlock, isTowering)
            val clickPos = computeFaceClickPosition(face)

            if (sneakEdge) {
                packet.inputData.add(PlayerAuthInputData.SNEAKING)
            }

            val aim = if (exactFaceAim) {
                computeAimToBlockFace(pos, targetBlock, clickPos)
            } else {
                computeAimRotation(rot, moveVec, isJumping)
            }

            if (rotate && rotationMode != RotationMode.NONE) {
                lastTargetAim = aim
                lastAimTime = now
                val stepped = stepRotation(rot, aim)
                currentAim = stepped
                packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
            }

            val originalSlot = player.inventory.heldItemSlot.coerceIn(0, 8)
            val needSwitch = slotAndItem.first != originalSlot && activeSlot != slotAndItem.first
            if (needSwitch) {
                if (previousSlot == null) previousSlot = originalSlot
                selectHotbarSlot(slotAndItem.first, slotAndItem.second)
                activeSlot = slotAndItem.first
            }

            placeBlockAt(
                blockPos = targetBlock,
                blockFace = face,
                clickPos = clickPos,
                hotbarSlot = slotAndItem.first,
                itemInHand = slotAndItem.second,
                playerPos = pos
            )

            if (switchBack && slotAndItem.first != originalSlot) {
                val restoreSlot = previousSlot ?: originalSlot
                val restoreItem = player.inventory.content.getOrNull(restoreSlot) ?: ItemData.AIR
                selectHotbarSlot(restoreSlot, restoreItem)
                previousSlot = null
                activeSlot = null
            }

            lastPlaceTime = now
            recentPlaces[targetBlock] = now
            nextDelay = computeNextDelay()
        } catch (_: Throwable) {
            // Keep client stable during transient packet/inventory states
        }
    }

    private fun pruneRecentPlaces(now: Long) {
        val it = recentPlaces.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > 450L) {
                it.remove()
            }
        }
        while (recentPlaces.size > 8) {
            val first = recentPlaces.keys.firstOrNull() ?: break
            recentPlaces.remove(first)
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
                    motion = Vector3f.from(
                        player.motionX * 0.1f,
                        (towerBoost * 0.85f).coerceAtLeast(0.32f),
                        player.motionZ * 0.1f
                    )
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
            PlacePattern.HUMAN -> {
                val g = (Random.nextFloat() + Random.nextFloat() + Random.nextFloat()) / 3f
                val offset = ((g * 2f - 1f) * jitter).toInt()
                (base + offset).toLong().coerceAtLeast(12L)
            }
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
                    (base + jitter + 30).toLong().coerceAtLeast(38L)
                } else {
                    (base / 2).toLong().coerceAtLeast(12L)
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

        val predX = if (predictMove && moveVec != null) pos.x + (moveVec.x * predictFactor).coerceIn(-0.6f, 0.6f) else pos.x
        val predZ = if (predictMove && moveVec != null) pos.z + (moveVec.z * predictFactor).coerceIn(-0.6f, 0.6f) else pos.z

        if (mode == ScaffoldMode.EXPAND && expandBlocks > 0) {
            val yawRad = Math.toRadians(rot.y.toDouble())
            val dirX = -sin(yawRad)
            val dirZ = cos(yawRad)
            return Vector3i.from(
                floor(predX + dirX * expandBlocks).toInt(),
                baseY,
                floor(predZ + dirZ * expandBlocks).toInt()
            )
        }

        if (mode == ScaffoldMode.DIAGONAL && moveVec != null) {
            val len = sqrt((moveVec.x * moveVec.x + moveVec.z * moveVec.z).toDouble())
            if (len > 0.02) {
                val dx = moveVec.x / len
                val dz = moveVec.z / len
                return Vector3i.from(
                    floor(predX + dx * 0.65).toInt(),
                    baseY,
                    floor(predZ + dz * 0.65).toInt()
                )
            }
        }

        return Vector3i.from(floor(predX).toInt(), baseY, floor(predZ).toInt())
    }

    private fun computeBestFace(playerPos: Vector3f, targetBlock: Vector3i, towering: Boolean): Int {
        if (towering) return 1 // Top face (UP)
        val dx = playerPos.x - (targetBlock.x + 0.5f)
        val dz = playerPos.z - (targetBlock.z + 0.5f)
        return when {
            abs(dx) < 0.35f && abs(dz) < 0.35f -> 1 // UP
            abs(dx) > abs(dz) -> if (dx > 0f) 5 else 4 // EAST (+X) / WEST (-X)
            else -> if (dz > 0f) 3 else 2 // SOUTH (+Z) / NORTH (-Z)
        }
    }

    /**
     * Exact face-aligned click coordinates in [0, 1] block space for Bedrock PE.
     */
    private fun computeFaceClickPosition(blockFace: Int): Vector3f {
        val r = { if (clickJitter) 0.22f + Random.nextFloat() * 0.56f else 0.5f }
        return when (blockFace) {
            0 -> Vector3f.from(r(), 0.0f, r()) // DOWN
            1 -> Vector3f.from(r(), 1.0f, r()) // UP
            2 -> Vector3f.from(r(), r(), 0.0f) // NORTH (-Z)
            3 -> Vector3f.from(r(), r(), 1.0f) // SOUTH (+Z)
            4 -> Vector3f.from(0.0f, r(), r()) // WEST (-X)
            5 -> Vector3f.from(1.0f, r(), r()) // EAST (+X)
            else -> Vector3f.from(0.5f, 1.0f, 0.5f)
        }
    }

    private fun computeAimToBlockFace(playerPos: Vector3f, targetBlock: Vector3i, clickPos: Vector3f): Vector3f {
        val eyeX = playerPos.x
        val eyeY = playerPos.y + eyeHeight
        val eyeZ = playerPos.z

        val hitX = targetBlock.x + clickPos.x
        val hitY = targetBlock.y + clickPos.y
        val hitZ = targetBlock.z + clickPos.z

        val dx = (hitX - eyeX).toDouble()
        val dy = (hitY - eyeY).toDouble()
        val dz = (hitZ - eyeZ).toDouble()
        val hDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001)

        val yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, hDist))).toFloat().coerceIn(-89.9f, 89.9f)
        return Vector3f.from(pitch, yaw, 0f)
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
            mode == ScaffoldMode.TOWER && isJumping -> 88.5f
            mode == ScaffoldMode.TELLEY -> 80.5f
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
            RotationMode.HUMAN -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                val dist = sqrt(dy * dy + dp * dp)
                val factor = when {
                    dist < 5f -> 0.38f
                    dist < 18f -> 0.55f
                    else -> 0.72f
                }
                nextYaw = base.y + (dy * factor).coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + (dp * factor).coerceIn(-maxStep, maxStep)).coerceIn(-89.9f, 89.9f)
            }
            RotationMode.SMOOTH -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                nextYaw = base.y + (dy * 0.45f).coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + (dp * 0.45f).coerceIn(-maxStep, maxStep)).coerceIn(-89.9f, 89.9f)
            }
            RotationMode.LINEAR -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                nextYaw = base.y + dy.coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + dp.coerceIn(-maxStep, maxStep)).coerceIn(-89.9f, 89.9f)
            }
        }

        if (rotationJitter > 0f) {
            nextYaw += (Random.nextFloat() - 0.5f) * rotationJitter * 2f
            nextPitch = (nextPitch + (Random.nextFloat() - 0.5f) * rotationJitter * 2f).coerceIn(-89.9f, 89.9f)
        }

        if (gcdFix) {
            val gcd = 0.15f
            val dy = wrapAngle180(nextYaw - base.y)
            val dp = nextPitch - base.x
            nextYaw = base.y + (dy / gcd).roundToInt() * gcd
            nextPitch = (base.x + (dp / gcd).roundToInt() * gcd).coerceIn(-89.9f, 89.9f)
        }

        return Vector3f.from(nextPitch, nextYaw, 0f)
    }

    private fun resolveBlockSlot(): Pair<Int, ItemData>? {
        val inv = session.localPlayer.inventory
        val heldSlot = inv.heldItemSlot.coerceIn(0, 8)
        val heldItem = inv.hand

        if (isPlaceableItem(heldItem) && !largestStack) {
            return heldSlot to heldItem
        }

        if (!autoSelect) {
            return if (isPlaceableItem(heldItem)) heldSlot to heldItem else null
        }

        var bestSlot = -1
        var bestItem: ItemData? = null
        var bestCount = 0

        for (slot in 0..8) {
            val item = inv.content.getOrNull(slot) ?: continue
            if (!isPlaceableItem(item)) continue
            if (!largestStack) {
                return slot to item
            }
            if (item.count > bestCount) {
                bestCount = item.count
                bestSlot = slot
                bestItem = item
            }
        }

        return if (bestSlot != -1 && bestItem != null) {
            bestSlot to bestItem
        } else if (isPlaceableItem(heldItem)) {
            heldSlot to heldItem
        } else {
            null
        }
    }

    private fun restorePreviousSlotIfNeeded() {
        val slot = previousSlot ?: return
        if (!isSessionCreated) return
        try {
            val item = session.localPlayer.inventory.content.getOrNull(slot) ?: ItemData.AIR
            selectHotbarSlot(slot, item)
        } catch (_: Throwable) {
        }
    }

    private fun isPlaceableItem(item: ItemData): Boolean {
        if (item === ItemData.AIR || item.count <= 0) return false
        if (!filterNonBlocks) return true

        val id = try {
            item.definition?.identifier?.lowercase().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (id.isEmpty()) return true

        val blockedKeywords = listOf(
            "sword", "pickaxe", "axe", "shovel", "hoe",
            "bow", "crossbow", "trident", "shears", "flint_and_steel",
            "helmet", "chestplate", "leggings", "boots", "elytra", "shield", "totem",
            "apple", "beef", "porkchop", "chicken", "mutton", "rabbit", "bread",
            "carrot", "potato", "beetroot", "melon_slice", "cookie", "pie", "stew", "soup",
            "potion", "milk", "water_bucket", "lava_bucket", "bucket", "ender_pearl",
            "snowball", "egg", "firework", "compass", "clock", "map", "paper", "book",
            "arrow", "rod", "stick", "string", "feather", "bone", "diamond", "ingot",
            "nugget", "coal", "emerald", "redstone_dust", "dye", "seed", "spawn_egg"
        )
        return blockedKeywords.none { id.contains(it) }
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
        clickPos: Vector3f,
        hotbarSlot: Int,
        itemInHand: ItemData,
        playerPos: Vector3f
    ) {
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
        HUMAN,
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
        HUMAN,
        SMOOTH,
        LINEAR,
        BACKWARD
    }
}