package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.Entity
import com.retrivedmods.wclient.game.entity.EntityUnknown
import com.retrivedmods.wclient.game.entity.LocalPlayer
import com.retrivedmods.wclient.game.entity.MobList
import com.retrivedmods.wclient.game.entity.Player
import com.retrivedmods.wclient.game.friend.FriendManager
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class WAuraModule : Module("WAura", ModuleCategory.Combat) {

    // Core targeting
    private val targetMode by enumValue("target_mode", TargetMode.SINGLE, TargetMode::class.java)
    private val sortMode by enumValue("sort", SortMode.DISTANCE, SortMode::class.java)
    private val rangeValue by floatValue("range", 50f, 2f..50f)
    private val minRange by floatValue("min_range", 0f, 0f..10f)
    private val maxTargets by intValue("max_targets", 5, 1..15)
    private val switchDelay by intValue("switch_delay", 100, 20..500)
    private val switchPauseMs by intValue("switch_pause_ms", 0, 0..300)
    private val lockTarget by boolValue("lock_target", true)
    private val fovLimit by floatValue("fov", 180f, 30f..180f)

    // Entity filters
    private val playersOnly by boolValue("players_only", true)
    private val mobsOnly by boolValue("mobs_only", false)
    private val antiBot by boolValue("anti_bot", true)
    private val ignoreFriends by boolValue("ignore_friends", true)

    // Click patterns & timing
    private val clickPattern by enumValue("click_pattern", ClickPattern.RANDOM, ClickPattern::class.java)
    private val minCps by intValue("min_cps", 12, 1..50)
    private val maxCps by intValue("max_cps", 18, 1..50)
    private val hitChance by intValue("hit_chance", 100, 10..100)
    private val packets by intValue("packets", 1, 1..10)
    private val autoSprint by boolValue("auto_sprint", false)
    private val stopSprintOnHit by boolValue("stop_sprint_on_hit", false)

    // Legit raycast & hitbox-clamped rotation (NO hitbox expansion)
    private val rayCast by boolValue("ray_cast", true)
    private val rotateOnHit by boolValue("rotate_on_hit", true)
    private val rotationMode by enumValue("rotation_mode", RotationMode.SMOOTH, RotationMode::class.java)
    private val aimPoint by enumValue("aim_point", AimPoint.CLOSEST, AimPoint::class.java)
    private val rotationSpeed by floatValue("rotation_speed", 42f, 5f..180f)
    private val rotationLingerMs by intValue("rotation_linger_ms", 350, 0..1500)
    private val rotationJitter by floatValue("rotation_jitter", 0.35f, 0f..5f)
    private val silentRotate by boolValue("silent_rotate", true)
    private val gcdFix by boolValue("gcd_fix", true)
    private val predictMotion by boolValue("predict_motion", true)
    private val predictTicks by floatValue("predict_ticks", 1.5f, 0.5f..5.0f)

    // Optional Teleport Aura & Strafe Orbit
    private val tpAura by boolValue("tp_aura", false)
    private val tpBehind by boolValue("tp_behind", true)
    private val tpSpeed by intValue("tp_speed", 120, 20..500)
    private val tpYOffset by floatValue("tp_y_offset", 0.0f, -5f..5f)
    private val keepDistance by floatValue("keep_distance", 2.0f, 0.5f..8f)
    private val strafe by boolValue("strafe", false)
    private val strafeSpeed by floatValue("strafe_speed", 8.0f, 1f..25f)
    private val strafeRadius by floatValue("strafe_radius", 2.5f, 1f..6f)
    private val verticalMatch by boolValue("vertical_match", false)

    // Exact Minecraft Bedrock player hitbox half-width & height (no expansion)
    private val playerHalfWidth = 0.3f
    private val playerHeight = 1.8f
    private val eyeHeight = 1.62f

    // Runtime state
    private var lastAttackNanoTime = 0L
    private var nextAttackDelayNanos = 60_000_000L
    private var lastSwitchTime = 0L
    private var switchIndex = 0
    private var currentTarget: Entity? = null
    private var lastTargetId = -1L
    private var clickCounter = 0
    private var wavePhase = 0.0
    private var tpCooldown = 0L
    private var strafeAngleDeg = 0f

    // Manual hit tracking (for rotate_on_hit)
    private var lastHitTargetId = -1L
    private var lastHitTime = 0L

    // Rotation & prediction state
    private var currentAim: Vector3f? = null
    private var lastTargetAim: Vector3f? = null
    private var lastAimTime = 0L
    private val lastPositions = mutableMapOf<Long, Vector3f>()

    override fun onEnabled() {
        super.onEnabled()
        resetState()
    }

    override fun onDisabled() {
        super.onDisabled()
        resetState()
    }

    override fun onDisconnect(reason: String) {
        resetState()
    }

    private fun resetState() {
        lastAttackNanoTime = 0L
        nextAttackDelayNanos = 60_000_000L
        lastSwitchTime = 0L
        switchIndex = 0
        currentTarget = null
        lastTargetId = -1L
        clickCounter = 0
        wavePhase = 0.0
        tpCooldown = 0L
        strafeAngleDeg = 0f
        lastHitTargetId = -1L
        lastHitTime = 0L
        currentAim = null
        lastTargetAim = null
        lastAimTime = 0L
        lastPositions.clear()
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet

        try {
            // Detect manual/incoming outgoing player attacks so we smoothly rotate onto the hit target
            if (packet is InventoryTransactionPacket &&
                packet.transactionType == InventoryTransactionType.ITEM_USE_ON_ENTITY &&
                packet.actionType == 1
            ) {
                val attackedId = packet.runtimeEntityId
                val attackedEntity = session.level.entityMap[attackedId]
                if (attackedEntity != null && attackedEntity.isTarget()) {
                    lastHitTargetId = attackedId
                    lastHitTime = System.currentTimeMillis()
                    currentTarget = attackedEntity

                    val aim = calculateRotationToHitbox(attackedEntity)
                    lastTargetAim = aim
                    lastAimTime = lastHitTime

                    // Snap packet clickPosition strictly inside target's real hitbox bounds
                    val hitPoint = getAimPointInsideHitbox(attackedEntity)
                    val basePos = attackedEntity.vec3Position
                    packet.clickPosition = Vector3f.from(
                        (hitPoint.x - basePos.x).coerceIn(-playerHalfWidth, playerHalfWidth),
                        (hitPoint.y - basePos.y).coerceIn(0f, playerHeight),
                        (hitPoint.z - basePos.z).coerceIn(-playerHalfWidth, playerHalfWidth)
                    )
                }
                return
            }

            if (packet !is PlayerAuthInputPacket) return

            val nowNanos = System.nanoTime()
            val nowMillis = System.currentTimeMillis()
            val player = session.localPlayer

            // Priority 1: If player just hit someone manually and rotate_on_hit is active, smoothly track them
            if (rotateOnHit && lastHitTargetId != -1L && nowMillis - lastHitTime <= rotationLingerMs) {
                val hitEntity = session.level.entityMap[lastHitTargetId]
                if (hitEntity != null && hitEntity.isTarget() && hitEntity.distance(player) <= rangeValue) {
                    val aim = calculateRotationToHitbox(hitEntity)
                    lastTargetAim = aim
                    lastAimTime = nowMillis
                    val stepped = stepRotation(packet.rotation, aim)
                    currentAim = stepped
                    if (rotationMode != RotationMode.NONE && silentRotate) {
                        packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
                    }
                }
            }

            val targets = searchForTargets()
            if (targets.isEmpty()) {
                currentTarget = null
                lastTargetId = -1L
                applyLingerRotation(packet, nowMillis)
                return
            }

            // Track positions for motion prediction
            if (predictMotion) {
                if (lastPositions.size > 64) lastPositions.clear()
                for (entity in targets) {
                    lastPositions.putIfAbsent(entity.runtimeEntityId, entity.vec3Position)
                }
            }

            val selected = selectTargets(targets, nowMillis)
            val primary = selected.firstOrNull() ?: return

            if (primary.runtimeEntityId != lastTargetId) {
                lastTargetId = primary.runtimeEntityId
                if (switchPauseMs > 0) {
                    lastAttackNanoTime = nowNanos
                    nextAttackDelayNanos = switchPauseMs * 1_000_000L
                }
            }

            if (autoSprint && !packet.inputData.contains(PlayerAuthInputData.SPRINTING)) {
                packet.inputData.add(PlayerAuthInputData.SPRINTING)
            }

            // Smooth legit rotation onto the exact real hitbox
            val targetAim = calculateRotationToHitbox(primary)
            lastTargetAim = targetAim
            lastAimTime = nowMillis
            val appliedAim = stepRotation(packet.rotation, targetAim)
            currentAim = appliedAim

            if (rotationMode != RotationMode.NONE && silentRotate) {
                packet.rotation = Vector3f.from(appliedAim.x, appliedAim.y, packet.rotation.z)
            }

            // Update position history for next tick prediction
            if (predictMotion) {
                for (entity in targets) {
                    lastPositions[entity.runtimeEntityId] = entity.vec3Position
                }
            }

            if (nowNanos - lastAttackNanoTime < nextAttackDelayNanos) return

            // Strict raycast against exact 0.6 x 1.8 x 0.6 hitbox (no expansion)
            if (rayCast && rotationMode != RotationMode.NONE && !isRayHittingExactHitbox(primary, appliedAim)) {
                return
            }

            if (hitChance < 100 && Random.nextInt(100) >= hitChance) {
                lastAttackNanoTime = nowNanos
                nextAttackDelayNanos = computeNextDelayNanos()
                return
            }

            if (stopSprintOnHit && packet.inputData.contains(PlayerAuthInputData.SPRINTING)) {
                packet.inputData.remove(PlayerAuthInputData.SPRINTING)
                packet.inputData.add(PlayerAuthInputData.STOP_SPRINTING)
            }

            val burst = packets.coerceIn(1, 10)
            for (target in selected) {
                val dist = target.distance(player)
                if (dist in minRange..rangeValue) {
                    if (tpAura && nowMillis - tpCooldown >= tpSpeed) {
                        teleportTo(target)
                        tpCooldown = nowMillis
                    }
                    repeat(burst) {
                        player.attack(target)
                    }
                    lastHitTargetId = target.runtimeEntityId
                    lastHitTime = nowMillis
                }
            }

            if (strafe) {
                strafeAroundTarget(primary)
            }

            lastAttackNanoTime = nowNanos
            nextAttackDelayNanos = computeNextDelayNanos()
        } catch (_: Throwable) {
            // Guard against transient entity/packet states during world transitions
        }
    }

    private fun selectTargets(targets: List<Entity>, nowMillis: Long): List<Entity> {
        return when (targetMode) {
            TargetMode.SINGLE -> {
                val chosen = if (lockTarget) {
                    currentTarget?.takeIf { candidate ->
                        targets.any { it.runtimeEntityId == candidate.runtimeEntityId }
                    } ?: targets.first()
                } else {
                    targets.first()
                }
                currentTarget = chosen
                listOf(chosen)
            }
            TargetMode.SWITCH -> {
                if (nowMillis - lastSwitchTime >= switchDelay) {
                    switchIndex = (switchIndex + 1) % targets.size
                    lastSwitchTime = nowMillis
                }
                val chosen = targets[switchIndex % targets.size]
                currentTarget = chosen
                listOf(chosen)
            }
            TargetMode.MULTI -> {
                currentTarget = targets.first()
                targets.take(maxTargets.coerceAtLeast(1))
            }
        }
    }

    private fun computeNextDelayNanos(): Long {
        val lo = min(minCps, maxCps).coerceIn(1, 50)
        val hi = max(minCps, maxCps).coerceIn(lo, 50)
        clickCounter++

        val delayMs = when (clickPattern) {
            ClickPattern.NORMAL -> 1000L / hi
            ClickPattern.RANDOM -> {
                val cps = if (lo == hi) lo else Random.nextInt(lo, hi + 1)
                1000L / cps
            }
            ClickPattern.BURST -> {
                if (clickCounter % 4 == 0) Random.nextLong(120L, 220L)
                else (1000L / hi).coerceAtLeast(15L)
            }
            ClickPattern.BUTTERFLY -> {
                if (clickCounter % 2 == 0) Random.nextLong(18L, 38L)
                else (1000L / lo).coerceAtLeast(35L)
            }
            ClickPattern.JITTER -> {
                val base = (lo + hi) / 2f
                val spread = (hi - lo).coerceAtLeast(2).toFloat()
                val eff = (base + (Random.nextFloat() - 0.5f) * spread * 1.4f).coerceIn(1f, 55f)
                (1000f / eff).toLong().coerceAtLeast(15L)
            }
            ClickPattern.DOUBLE -> {
                if (clickCounter % 2 == 0) Random.nextLong(15L, 30L)
                else (1000L / ((lo + hi) / 2).coerceAtLeast(1)).coerceAtLeast(45L)
            }
            ClickPattern.WAVE -> {
                wavePhase = (wavePhase + 0.35) % (Math.PI * 2)
                val t = (sin(wavePhase) * 0.5 + 0.5).toFloat()
                val eff = (lo + (hi - lo) * t).coerceIn(1f, 55f)
                (1000f / eff).toLong().coerceAtLeast(15L)
            }
        }

        return delayMs.coerceAtLeast(12L) * 1_000_000L
    }

    private fun applyLingerRotation(packet: PlayerAuthInputPacket, nowMillis: Long) {
        if (rotationMode == RotationMode.NONE || !silentRotate) {
            currentAim = null
            return
        }
        val linger = lastTargetAim ?: return
        if (rotationLingerMs > 0 && nowMillis - lastAimTime <= rotationLingerMs) {
            val stepped = stepRotation(packet.rotation, linger)
            currentAim = stepped
            packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
        } else {
            currentAim = null
            lastTargetAim = null
        }
    }

    private fun stepRotation(fallback: Vector3f, target: Vector3f): Vector3f {
        val base = currentAim ?: fallback
        var nextPitch = target.x
        var nextYaw = target.y
        val maxStep = rotationSpeed.coerceIn(5f, 180f)

        when (rotationMode) {
            RotationMode.NONE -> return fallback
            RotationMode.SNAP -> {
                // Direct aim to hitbox point
            }
            RotationMode.SMOOTH -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                val ease = if (abs(dy) < 12f) 0.55f else 0.38f
                nextYaw = base.y + (dy * ease).coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + (dp * ease).coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
            RotationMode.LINEAR -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                nextYaw = base.y + dy.coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + dp.coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
            RotationMode.RANDOMIZED -> {
                val dy = wrapAngle180(target.y - base.y)
                val dp = target.x - base.x
                val step = (maxStep * (0.7f + Random.nextFloat() * 0.45f)).coerceIn(5f, 180f)
                val j = rotationJitter.coerceAtLeast(0.2f)
                nextYaw = base.y + dy.coerceIn(-step, step) + (Random.nextFloat() - 0.5f) * j * 2f
                nextPitch = (base.x + dp.coerceIn(-step, step) + (Random.nextFloat() - 0.5f) * j * 2f)
                    .coerceIn(-90f, 90f)
            }
        }

        if (rotationMode != RotationMode.RANDOMIZED && rotationJitter > 0f) {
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

    /**
     * Exact slab-method raycast against a standard 0.6 x 1.8 x 0.6 player hitbox.
     * No hitbox expansion is applied.
     */
    private fun isRayHittingExactHitbox(target: Entity, rotation: Vector3f): Boolean {
        val eye = session.localPlayer.vec3Position.add(0f, eyeHeight, 0f)
        val yawRad = Math.toRadians(rotation.y.toDouble())
        val pitchRad = Math.toRadians(rotation.x.toDouble())

        val dirX = (-sin(yawRad) * cos(pitchRad)).toFloat()
        val dirY = (-sin(pitchRad)).toFloat()
        val dirZ = (cos(yawRad) * cos(pitchRad)).toFloat()

        val pos = target.vec3Position
        val minX = pos.x - playerHalfWidth
        val maxX = pos.x + playerHalfWidth
        val minY = pos.y
        val maxY = pos.y + playerHeight
        val minZ = pos.z - playerHalfWidth
        val maxZ = pos.z + playerHalfWidth

        var tMin = 0f
        var tMax = rangeValue

        fun slab(origin: Float, dir: Float, bMin: Float, bMax: Float): Boolean {
            if (abs(dir) < 1e-6f) return origin in bMin..bMax
            val inv = 1f / dir
            var t1 = (bMin - origin) * inv
            var t2 = (bMax - origin) * inv
            if (t1 > t2) {
                val tmp = t1
                t1 = t2
                t2 = tmp
            }
            tMin = max(tMin, t1)
            tMax = min(tMax, t2)
            return tMin <= tMax
        }

        return slab(eye.x, dirX, minX, maxX) &&
                slab(eye.y, dirY, minY, maxY) &&
                slab(eye.z, dirZ, minZ, maxZ)
    }

    /**
     * Returns a point strictly inside the target's real 0.6 x 1.8 x 0.6 hitbox.
     */
    private fun getAimPointInsideHitbox(target: Entity): Vector3f {
        val eye = session.localPlayer.vec3Position.add(0f, eyeHeight, 0f)
        val to = getPredictedPosition(target)

        // Inner margin keeps aim comfortably inside real bounds
        val innerW = playerHalfWidth * 0.85f
        val minX = to.x - innerW
        val maxX = to.x + innerW
        val minY = to.y + 0.1f
        val maxY = to.y + playerHeight - 0.1f
        val minZ = to.z - innerW
        val maxZ = to.z + innerW

        return when (aimPoint) {
            AimPoint.CLOSEST -> Vector3f.from(
                eye.x.coerceIn(minX, maxX),
                eye.y.coerceIn(minY, maxY),
                eye.z.coerceIn(minZ, maxZ)
            )
            AimPoint.HEAD -> Vector3f.from(to.x, to.y + 1.52f, to.z)
            AimPoint.BODY -> Vector3f.from(to.x, to.y + 0.95f, to.z)
            AimPoint.FEET -> Vector3f.from(to.x, to.y + 0.25f, to.z)
            AimPoint.RANDOM -> Vector3f.from(
                to.x + (Random.nextFloat() - 0.5f) * innerW * 1.4f,
                minY + Random.nextFloat() * (maxY - minY),
                to.z + (Random.nextFloat() - 0.5f) * innerW * 1.4f
            )
        }
    }

    private fun calculateRotationToHitbox(target: Entity): Vector3f {
        val eye = session.localPlayer.vec3Position.add(0f, eyeHeight, 0f)
        val aimPos = getAimPointInsideHitbox(target)

        val dx = (aimPos.x - eye.x).toDouble()
        val dy = (aimPos.y - eye.y).toDouble()
        val dz = (aimPos.z - eye.z).toDouble()
        val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)

        val yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, horizDist))).toFloat().coerceIn(-90f, 90f)
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun searchForTargets(): List<Entity> {
        val player = session.localPlayer
        val minR = min(minRange, rangeValue).toDouble()
        val maxR = max(minRange, rangeValue).toDouble()
        val useFov = fovLimit < 179.9f

        val filtered = session.level.entityMap.values
            .asSequence()
            .filter { it.isTarget() }
            .filter {
                val d = it.distance(player)
                d in minR..maxR
            }
            .filter { !useFov || angleTo(it) <= fovLimit }
            .toList()

        return when (sortMode) {
            SortMode.DISTANCE -> filtered.sortedBy { it.distance(player) }
            SortMode.ANGLE -> filtered.sortedBy { angleTo(it) }
            SortMode.RANDOM -> filtered.shuffled()
        }
    }

    private fun Entity.isTarget(): Boolean = when (this) {
        is LocalPlayer -> false
        is Player -> {
            if (mobsOnly) false
            else if (ignoreFriends && FriendManager.isFriend(uuid)) false
            else if (antiBot && isBot()) false
            else true
        }
        is EntityUnknown -> {
            if (mobsOnly) identifier in MobList.mobTypes
            else !playersOnly && identifier in MobList.mobTypes
        }
        else -> false
    }

    private fun Player.isBot(): Boolean {
        if (this is LocalPlayer) return false
        val entry = session.level.playerMap[uuid] ?: return true
        val name = entry.name?.toString()?.trim().orEmpty()
        if (name.isEmpty()) return true
        val xuid = entry.xuid.orEmpty()
        if (xuid.isEmpty() || xuid == "0") return true
        return false
    }

    private fun getPredictedPosition(target: Entity): Vector3f {
        val curr = target.vec3Position
        if (!predictMotion) return curr
        val prev = lastPositions[target.runtimeEntityId] ?: return curr
        val dx = curr.x - prev.x
        val dy = curr.y - prev.y
        val dz = curr.z - prev.z
        return Vector3f.from(
            curr.x + dx * predictTicks,
            curr.y + dy * predictTicks,
            curr.z + dz * predictTicks
        )
    }

    private fun teleportTo(entity: Entity) {
        val player = session.localPlayer
        val pos = entity.vec3Position

        val tpPos = if (tpBehind) {
            val yawRad = Math.toRadians(entity.vec3Rotation.y.toDouble())
            val bx = sin(yawRad).toFloat()
            val bz = -cos(yawRad).toFloat()
            Vector3f.from(
                pos.x + bx * keepDistance,
                pos.y + tpYOffset,
                pos.z + bz * keepDistance
            )
        } else {
            val diff = pos.sub(player.vec3Position)
            val len = diff.length()
            if (len < 1e-4f) {
                Vector3f.from(pos.x, pos.y + tpYOffset, pos.z)
            } else {
                Vector3f.from(
                    pos.x - (diff.x / len) * keepDistance,
                    pos.y + tpYOffset,
                    pos.z - (diff.z / len) * keepDistance
                )
            }
        }

        val aim = calculateRotationToHitbox(entity)
        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = tpPos
                rotation = aim
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(false)
                tick = player.tickExists
            }
        )
    }

    private fun strafeAroundTarget(entity: Entity) {
        val player = session.localPlayer
        val pos = entity.vec3Position

        strafeAngleDeg = (strafeAngleDeg + strafeSpeed) % 360f
        val rad = Math.toRadians(strafeAngleDeg.toDouble())
        val x = (strafeRadius * cos(rad)).toFloat()
        val z = (strafeRadius * sin(rad)).toFloat()
        val y = if (verticalMatch) pos.y + tpYOffset else player.vec3Position.y

        val aim = calculateRotationToHitbox(entity)
        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = Vector3f.from(pos.x + x, y, pos.z + z)
                rotation = aim
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(true)
                tick = player.tickExists
            }
        )
    }

    private fun wrapAngle180(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    private fun angleTo(target: Entity): Float {
        val aim = calculateRotationToHitbox(target)
        return abs(wrapAngle180(aim.y - session.localPlayer.vec3Rotation.y))
    }

    enum class TargetMode {
        SINGLE,
        SWITCH,
        MULTI
    }

    enum class SortMode {
        DISTANCE,
        ANGLE,
        RANDOM
    }

    enum class ClickPattern {
        NORMAL,
        RANDOM,
        BURST,
        BUTTERFLY,
        JITTER,
        DOUBLE,
        WAVE
    }

    enum class RotationMode {
        NONE,
        SNAP,
        SMOOTH,
        LINEAR,
        RANDOMIZED
    }

    enum class AimPoint {
        CLOSEST,
        HEAD,
        BODY,
        FEET,
        RANDOM
    }
}