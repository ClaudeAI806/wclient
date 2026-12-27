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

class SmartAuraModule : Module("SmartAura", ModuleCategory.Combat) {

    // Core targeting (closet combat defaults)
    private val priority by enumValue("priority", PriorityMode.SMART, PriorityMode::class.java)
    private val range by floatValue("range", 3.4f, 2.0f..6.0f)
    private val minRange by floatValue("min_range", 0.0f, 0.0f..2.5f)
    private val dynamicRange by boolValue("dynamic_range", true)
    private val fov by floatValue("fov", 85f, 20f..180f)
    private val lockTarget by boolValue("lock_target", true)
    private val maxTargetAgeMs by intValue("lock_memory_ms", 1200, 200..3000)

    // Entity filters
    private val playersOnly by boolValue("players_only", true)
    private val mobs by boolValue("mobs", false)
    private val antiBot by boolValue("anti_bot", true)
    private val ignoreFriends by boolValue("ignore_friends", true)

    // Click patterns & CPS
    private val clickPattern by enumValue("click_pattern", ClickPattern.HUMAN_NORMAL, ClickPattern::class.java)
    private val minCps by intValue("min_cps", 8, 1..22)
    private val maxCps by intValue("max_cps", 13, 1..25)
    private val cpsJitter by intValue("cps_jitter", 2, 0..6)
    private val spikeChance by intValue("spike_chance", 8, 0..30)
    private val hitChance by intValue("hit_chance", 94, 50..100)
    private val missSwing by boolValue("miss_swing", true)

    // Human-like timing & combat feel
    private val reactionDelayMs by intValue("reaction_delay_ms", 90, 0..350)
    private val switchPauseMs by intValue("switch_pause_ms", 110, 0..400)
    private val hurtDelayMs by intValue("hurt_delay_ms", 0, 0..500)
    private val wtapOnHit by boolValue("wtap_on_hit", true)
    private val wtapChance by intValue("wtap_chance", 45, 0..100)
    private val wtapMs by intValue("wtap_ms", 65, 20..180)
    private val onlyWhileMoving by boolValue("only_moving", false)
    private val preferCrits by boolValue("prefer_crits", false)
    private val stopInContainer by boolValue("stop_in_inventory", true)

    // Hitbox-only ray-cast (zero hitbox expansion)
    private val rayCast by boolValue("ray_cast", true)
    private val hitboxMargin by floatValue("hitbox_margin", 0.03f, 0.0f..0.12f)
    private val clampOutgoingHits by boolValue("clamp_outgoing_hits", true)
    private val requireSwing by boolValue("require_swing", true)

    // Legit rotation & tracking
    private val rotationMode by enumValue("rotation_mode", RotationMode.HUMAN, RotationMode::class.java)
    private val aimPoint by enumValue("aim_point", AimPoint.ADAPTIVE, AimPoint::class.java)
    private val rotationSpeed by floatValue("rotation_speed", 24f, 4f..90f)
    private val aimDrift by floatValue("aim_drift", 0.45f, 0.0f..2.5f)
    private val multipointDriftSpeed by floatValue("point_drift_speed", 0.06f, 0.01f..0.25f)
    private val rotationLingerMs by intValue("rotation_linger_ms", 420, 0..1500)
    private val silentRotate by boolValue("silent_rotate", true)
    private val rotateOnHit by boolValue("rotate_on_hit", true)
    private val gcdFix by boolValue("gcd_fix", true)
    private val predictMotion by boolValue("predict_motion", true)
    private val predictTicks by floatValue("predict_ticks", 1.2f, 0.2f..3.5f)
    private val overshootDamp by boolValue("overshoot_damp", true)

    // Exact Minecraft Bedrock player hitbox (NO expansion)
    private val playerHalfWidth = 0.3f
    private val playerHeight = 1.8f
    private val eyeHeight = 1.62f

    // Runtime state
    private var lastAttackNano = 0L
    private var nextDelayNanos = 90_000_000L
    private var clickCounter = 0
    private var burstRemaining = 0
    private var wavePhase = 0.0
    private var currentEffectiveRange = 3.4f

    // Target & reaction tracking
    private var lockedTargetId = -1L
    private var lastTargetAcquireTime = 0L
    private var lastSwitchTime = 0L
    private var lastManualHitId = -1L
    private var lastManualHitTime = 0L
    private var lastHitOnTargetTime = 0L

    // Rotation & multipoint drift state
    private var currentAim: Vector3f? = null
    private var lastTargetAim: Vector3f? = null
    private var lastAimTime = 0L
    private var aimOffsetX = 0f
    private var aimOffsetY = 0.65f
    private var aimOffsetZ = 0f
    private var targetOffsetX = 0f
    private var targetOffsetY = 0.65f
    private var targetOffsetZ = 0f
    private var nextPointShiftTime = 0L
    private val lastPositions = mutableMapOf<Long, Vector3f>()

    // W-tap / sprint reset state
    private var wtapEndTime = 0L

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
        lastAttackNano = 0L
        nextDelayNanos = 90_000_000L
        clickCounter = 0
        burstRemaining = 0
        wavePhase = 0.0
        currentEffectiveRange = range
        lockedTargetId = -1L
        lastTargetAcquireTime = 0L
        lastSwitchTime = 0L
        lastManualHitId = -1L
        lastManualHitTime = 0L
        lastHitOnTargetTime = 0L
        currentAim = null
        lastTargetAim = null
        lastAimTime = 0L
        aimOffsetX = 0f
        aimOffsetY = 0.65f
        aimOffsetZ = 0f
        targetOffsetX = 0f
        targetOffsetY = 0.65f
        targetOffsetZ = 0f
        nextPointShiftTime = 0L
        lastPositions.clear()
        wtapEndTime = 0L
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet

        try {
            val nowMs = System.currentTimeMillis()
            val player = session.localPlayer

            // Clamp manual outgoing attacks strictly onto target's real hitbox & track target
            if (packet is InventoryTransactionPacket &&
                packet.transactionType == InventoryTransactionType.ITEM_USE_ON_ENTITY &&
                packet.actionType == 1
            ) {
                handleOutgoingAttackPacket(packet, player, nowMs)
                return
            }

            if (packet !is PlayerAuthInputPacket) return

            // Skip while inventory/container is open
            if (stopInContainer && player.openContainer != null) {
                applyLingerRotation(packet, nowMs)
                return
            }

            // Apply natural brief W-tap sprint reset window if active
            if (nowMs < wtapEndTime) {
                packet.inputData.add(PlayerAuthInputData.STOP_SPRINTING)
                packet.inputData.remove(PlayerAuthInputData.SPRINTING)
                packet.inputData.remove(PlayerAuthInputData.START_SPRINTING)
            }

            // Optional: pause when completely standing still
            if (onlyWhileMoving) {
                val speedSq = player.motionX * player.motionX + player.motionZ * player.motionZ
                if (speedSq < 0.0001f) {
                    applyLingerRotation(packet, nowMs)
                    return
                }
            }

            // Update slight natural range fluctuation
            if (dynamicRange && clickCounter % 4 == 0) {
                val fluctuation = Random.nextFloat() * 0.16f
                currentEffectiveRange = (range - fluctuation).coerceAtLeast(minRange + 0.5f)
            } else if (!dynamicRange) {
                currentEffectiveRange = range
            }

            // Find valid targets within range & FOV
            val target = selectBestTarget(player, nowMs)
            if (target == null) {
                if (lockedTargetId != -1L && nowMs - lastAimTime > maxTargetAgeMs) {
                    lockedTargetId = -1L
                }
                applyLingerRotation(packet, nowMs)
                return
            }

            // Update target acquisition / switch timers for human reaction feel
            if (target.runtimeEntityId != lockedTargetId) {
                val hadPrevious = lockedTargetId != -1L
                lockedTargetId = target.runtimeEntityId
                lastTargetAcquireTime = nowMs
                if (hadPrevious) {
                    lastSwitchTime = nowMs
                }
                shiftAimPoint(force = true, nowMs = nowMs)
            } else {
                shiftAimPoint(force = false, nowMs = nowMs)
            }

            // Compute desired look angle aimed inside the real hitbox
            val desiredAim = calculateAimToHitbox(player, target)
            val baseRotation = currentAim ?: packet.rotation
            val appliedAim = if (rotationMode == RotationMode.NONE) {
                packet.rotation
            } else {
                stepRotation(baseRotation, desiredAim)
            }

            lastTargetAim = desiredAim
            lastAimTime = nowMs
            currentAim = appliedAim

            if (rotationMode != RotationMode.NONE && silentRotate) {
                packet.rotation = Vector3f.from(appliedAim.x, appliedAim.y, packet.rotation.z)
            }

            // Human reaction delay after acquiring or switching target
            if (nowMs - lastTargetAcquireTime < reactionDelayMs) return
            if (lastSwitchTime > 0L && nowMs - lastSwitchTime < switchPauseMs) return

            // Optional hurt delay to avoid spamming into invulnerability frames
            if (hurtDelayMs > 0 && nowMs - lastHitOnTargetTime < hurtDelayMs) return

            // Optional crit preference: wait until falling slightly if jumping
            if (preferCrits && packet.delta.y > 0.02f) return

            // CPS / click pattern timer
            val nowNano = System.nanoTime()
            if (nowNano - lastAttackNano < nextDelayNanos) return

            // Ray-cast check against exact 0.6 x 1.8 x 0.6 hitbox using currently applied rotation
            val rayHitPoint = raycastHitbox(player, target, appliedAim)
            if (rayCast && rayHitPoint == null) {
                // Target is not under our current aim ray yet — wait naturally like a real player
                return
            }

            // Natural miss chance simulation
            if (hitChance < 100 && Random.nextInt(100) >= hitChance) {
                if (missSwing && requireSwing) {
                    player.swing()
                }
                scheduleNextClick(nowNano)
                return
            }

            // Send hitbox-accurate attack packet (never Vector3f.ZERO)
            val hitRelative = if (rayHitPoint != null) {
                toRelativeClampedHit(target, rayHitPoint)
            } else {
                toRelativeClampedHit(target, getTargetWorldPoint(target))
            }

            sendHitboxAttack(player, target, hitRelative)

            lastHitOnTargetTime = nowMs
            if (wtapOnHit && Random.nextInt(100) < wtapChance) {
                wtapEndTime = nowMs + wtapMs + Random.nextLong(-15L, 20L).coerceAtLeast(15L)
            }

            scheduleNextClick(nowNano)
            updatePositionHistory(target)
        } catch (_: Throwable) {
            // Keep client stable during world/entity transitions
        }
    }

    private fun handleOutgoingAttackPacket(
        packet: InventoryTransactionPacket,
        player: LocalPlayer,
        nowMs: Long
    ) {
        val target = session.level.entityMap[packet.runtimeEntityId] ?: return
        if (!isValidTarget(target, player)) return

        lastManualHitId = target.runtimeEntityId
        lastManualHitTime = nowMs
        lockedTargetId = target.runtimeEntityId
        lastAimTime = nowMs

        if (clampOutgoingHits) {
            val aimRot = currentAim ?: player.vec3Rotation
            val hitWorld = raycastHitbox(player, target, aimRot) ?: getTargetWorldPoint(target)
            packet.clickPosition = toRelativeClampedHit(target, hitWorld)
        }

        if (rotateOnHit && rotationMode != RotationMode.NONE) {
            val aim = calculateAimToHitbox(player, target)
            lastTargetAim = aim
            currentAim = stepRotation(currentAim ?: player.vec3Rotation, aim)
        }
    }

    private fun sendHitboxAttack(player: LocalPlayer, target: Entity, relativeHitPos: Vector3f) {
        if (requireSwing) {
            player.swing()
        }

        val attackPacket = InventoryTransactionPacket()
        attackPacket.transactionType = InventoryTransactionType.ITEM_USE_ON_ENTITY
        attackPacket.actionType = 1
        attackPacket.runtimeEntityId = target.runtimeEntityId
        attackPacket.hotbarSlot = player.inventory.heldItemSlot
        attackPacket.itemInHand = player.inventory.hand
        attackPacket.playerPosition = player.vec3Position
        attackPacket.clickPosition = relativeHitPos
        attackPacket.headPosition = Vector3f.from(
            player.vec3Position.x,
            player.vec3Position.y + eyeHeight,
            player.vec3Position.z
        )

        session.serverBound(attackPacket)
    }

    private fun selectBestTarget(player: LocalPlayer, nowMs: Long): Entity? {
        val candidates = session.level.entityMap.values.filter { entity ->
            if (!isValidTarget(entity, player)) return@filter false
            val dist = entity.distance(player)
            if (dist > currentEffectiveRange || dist < minRange) return@filter false
            angleToEntity(player, entity) <= fov
        }

        if (candidates.isEmpty()) return null

        // Prioritize the player we just hit manually if still valid & recent
        if (rotateOnHit && lastManualHitId != -1L && nowMs - lastManualHitTime <= maxTargetAgeMs) {
            candidates.firstOrNull { it.runtimeEntityId == lastManualHitId }?.let { return it }
        }

        // Stick to locked target if still inside range & FOV
        if (lockTarget && lockedTargetId != -1L) {
            candidates.firstOrNull { it.runtimeEntityId == lockedTargetId }?.let { return it }
        }

        return when (priority) {
            PriorityMode.DISTANCE -> candidates.minByOrNull { it.distance(player) }
            PriorityMode.FOV -> candidates.minByOrNull { angleToEntity(player, it) }
            PriorityMode.SMART -> candidates.minByOrNull { entity ->
                val distScore = entity.distance(player) * 18f
                val fovScore = angleToEntity(player, entity) * 0.9f
                distScore + fovScore
            }
        }
    }

    private fun isValidTarget(entity: Entity, player: LocalPlayer): Boolean {
        if (entity === player) return false
        if (entity.runtimeEntityId == player.runtimeEntityId) return false
        if (entity.uniqueEntityId == player.uniqueEntityId) return false

        val isPlayer = entity is Player
        val isMob = entity is EntityUnknown && entity.identifier in MobList.mobTypes

        if (playersOnly && !mobs && !isPlayer) return false
        if (!playersOnly && mobs && !isMob) return false
        if (!isPlayer && !isMob) return false

        if (isPlayer) {
            if (ignoreFriends && FriendManager.isFriend(entity.uuid)) return false
            if (antiBot && (entity.username.isBlank() || entity.isBot())) return false
        }
        return true
    }

    private fun Entity.isBot(): Boolean {
        if (this !is Player) return false
        val name = username
        if (name.length < 2 || name.length > 20) return true
        return false
    }

    private fun applyLingerRotation(packet: PlayerAuthInputPacket, nowMs: Long) {
        if (rotationMode == RotationMode.NONE || !silentRotate) {
            currentAim = null
            return
        }
        val lingerTarget = lastTargetAim ?: return
        if (rotationLingerMs > 0 && nowMs - lastAimTime <= rotationLingerMs) {
            val base = currentAim ?: packet.rotation
            val stepped = stepRotation(base, lingerTarget)
            currentAim = stepped
            packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
        } else {
            currentAim = null
            lastTargetAim = null
        }
    }

    private fun shiftAimPoint(force: Boolean, nowMs: Long) {
        val margin = hitboxMargin.coerceIn(0f, 0.12f)
        val maxOff = (playerHalfWidth - margin).coerceAtLeast(0.05f)

        if (force || nowMs >= nextPointShiftTime) {
            targetOffsetX = (Random.nextFloat() * 2f - 1f) * maxOff * 0.75f
            targetOffsetZ = (Random.nextFloat() * 2f - 1f) * maxOff * 0.75f
            targetOffsetY = when (aimPoint) {
                AimPoint.HEAD -> 1.38f + (Random.nextFloat() - 0.5f) * 0.16f
                AimPoint.CHEST -> 1.05f + (Random.nextFloat() - 0.5f) * 0.22f
                AimPoint.BODY -> 0.85f + (Random.nextFloat() - 0.5f) * 0.25f
                AimPoint.CLOSEST -> 0.90f + (Random.nextFloat() - 0.5f) * 0.45f
                AimPoint.ADAPTIVE -> 0.72f + Random.nextFloat() * 0.68f
            }.coerceIn(0.25f, playerHeight - 0.18f)

            nextPointShiftTime = nowMs + Random.nextLong(220L, 620L)
        }

        val speed = multipointDriftSpeed.coerceIn(0.01f, 0.35f)
        aimOffsetX += (targetOffsetX - aimOffsetX) * speed
        aimOffsetY += (targetOffsetY - aimOffsetY) * speed
        aimOffsetZ += (targetOffsetZ - aimOffsetZ) * speed
    }

    private fun getTargetWorldPoint(target: Entity): Vector3f {
        val base = predictEntityPosition(target)
        val player = session.localPlayer
        val eye = Vector3f.from(player.vec3Position.x, player.vec3Position.y + eyeHeight, player.vec3Position.z)
        val margin = hitboxMargin.coerceIn(0f, 0.12f)
        val hw = (playerHalfWidth - margin).coerceAtLeast(0.05f)

        return if (aimPoint == AimPoint.CLOSEST) {
            Vector3f.from(
                eye.x.coerceIn(base.x - hw, base.x + hw),
                eye.y.coerceIn(base.y + margin, base.y + playerHeight - margin),
                eye.z.coerceIn(base.z - hw, base.z + hw)
            )
        } else {
            Vector3f.from(
                (base.x + aimOffsetX).coerceIn(base.x - hw, base.x + hw),
                (base.y + aimOffsetY).coerceIn(base.y + margin, base.y + playerHeight - margin),
                (base.z + aimOffsetZ).coerceIn(base.z - hw, base.z + hw)
            )
        }
    }

    private fun predictEntityPosition(target: Entity): Vector3f {
        val current = target.vec3Position
        if (!predictMotion) return current
        val prev = lastPositions[target.runtimeEntityId] ?: return current
        val dx = (current.x - prev.x).coerceIn(-0.6f, 0.6f)
        val dy = (current.y - prev.y).coerceIn(-0.4f, 0.4f)
        val dz = (current.z - prev.z).coerceIn(-0.6f, 0.6f)
        return Vector3f.from(
            current.x + dx * predictTicks,
            current.y + dy * predictTicks * 0.5f,
            current.z + dz * predictTicks
        )
    }

    private fun updatePositionHistory(target: Entity) {
        if (lastPositions.size > 40) lastPositions.clear()
        lastPositions[target.runtimeEntityId] = target.vec3Position
    }

    private fun toRelativeClampedHit(target: Entity, worldHit: Vector3f): Vector3f {
        val base = target.vec3Position
        val margin = hitboxMargin.coerceIn(0f, 0.12f)
        val hw = (playerHalfWidth - margin).coerceAtLeast(0.05f)
        return Vector3f.from(
            (worldHit.x - base.x).coerceIn(-hw, hw),
            (worldHit.y - base.y).coerceIn(margin, playerHeight - margin),
            (worldHit.z - base.z).coerceIn(-hw, hw)
        )
    }

    private fun calculateAimToHitbox(player: LocalPlayer, target: Entity): Vector3f {
        val eye = Vector3f.from(player.vec3Position.x, player.vec3Position.y + eyeHeight, player.vec3Position.z)
        val point = getTargetWorldPoint(target)
        val dx = (point.x - eye.x).toDouble()
        val dy = (point.y - eye.y).toDouble()
        val dz = (point.z - eye.z).toDouble()
        val hDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001)

        val yaw = (Math.toDegrees(atan2(-dx, dz))).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, hDist))).toFloat().coerceIn(-89.9f, 89.9f)
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun stepRotation(current: Vector3f, target: Vector3f): Vector3f {
        var deltaPitch = target.x - current.x
        var deltaYaw = wrapAngle(target.y - current.y)
        val dist = sqrt(deltaPitch * deltaPitch + deltaYaw * deltaYaw)

        val baseSpeed = when (rotationMode) {
            RotationMode.NONE -> 0f
            RotationMode.LAZY -> rotationSpeed * 0.55f
            RotationMode.SMOOTH -> rotationSpeed
            RotationMode.HUMAN -> {
                // Slow down smoothly near target & speed up slightly on large turns
                val curve = when {
                    dist < 4f -> 0.42f
                    dist < 15f -> 0.78f
                    dist < 45f -> 1.05f
                    else -> 1.25f
                }
                rotationSpeed * curve
            }
            RotationMode.ADAPTIVE -> (rotationSpeed * (0.65f + (dist / 60f).coerceAtMost(0.9f)))
        }

        val maxStep = baseSpeed * (0.85f + Random.nextFloat() * 0.3f)
        var stepPitch = deltaPitch
        var stepYaw = deltaYaw

        if (dist > maxStep && maxStep > 0f) {
            val scale = maxStep / dist
            stepPitch *= scale
            stepYaw *= scale
        }

        if (overshootDamp && dist < 3.5f) {
            stepPitch *= 0.85f
            stepYaw *= 0.85f
        }

        // Subtle organic hand micro-drift
        if (aimDrift > 0f && rotationMode != RotationMode.NONE) {
            stepPitch += (Random.nextFloat() * 2f - 1f) * aimDrift * 0.45f
            stepYaw += (Random.nextFloat() * 2f - 1f) * aimDrift * 0.65f
        }

        if (gcdFix) {
            val sensitivity = 0.5f
            val f = sensitivity * 0.6f + 0.2f
            val gcd = f * f * f * 1.2f * 0.15f
            if (gcd > 0.0001f) {
                stepPitch = (stepPitch / gcd).roundToInt() * gcd
                stepYaw = (stepYaw / gcd).roundToInt() * gcd
            }
        }

        val nextPitch = (current.x + stepPitch).coerceIn(-89.9f, 89.9f)
        val nextYaw = current.y + stepYaw
        return Vector3f.from(nextPitch, nextYaw, current.z)
    }

    /**
     * Strict slab-method ray-cast against the exact 0.6 x 1.8 x 0.6 Bedrock player hitbox.
     * Returns the world-space intersection point if hit within currentEffectiveRange, else null.
     */
    private fun raycastHitbox(player: LocalPlayer, target: Entity, rotation: Vector3f): Vector3f? {
        val eye = Vector3f.from(
            player.vec3Position.x,
            player.vec3Position.y + eyeHeight,
            player.vec3Position.z
        )

        val pitchRad = Math.toRadians(rotation.x.toDouble())
        val yawRad = Math.toRadians(rotation.y.toDouble())
        val cosPitch = cos(pitchRad)
        val dirX = (-sin(yawRad) * cosPitch).toFloat()
        val dirY = (-sin(pitchRad)).toFloat()
        val dirZ = (cos(yawRad) * cosPitch).toFloat()

        val pos = target.vec3Position
        val minX = pos.x - playerHalfWidth
        val maxX = pos.x + playerHalfWidth
        val minY = pos.y
        val maxY = pos.y + playerHeight
        val minZ = pos.z - playerHalfWidth
        val maxZ = pos.z + playerHalfWidth

        var tMin = 0f
        var tMax = currentEffectiveRange

        fun slab(origin: Float, dir: Float, bMin: Float, bMax: Float): Boolean {
            if (abs(dir) < 1e-6f) {
                return origin in bMin..bMax
            }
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

        if (!slab(eye.x, dirX, minX, maxX)) return null
        if (!slab(eye.y, dirY, minY, maxY)) return null
        if (!slab(eye.z, dirZ, minZ, maxZ)) return null

        val hitDist = if (tMin >= 0f) tMin else tMax
        if (hitDist < 0f || hitDist > currentEffectiveRange) return null

        return Vector3f.from(
            eye.x + dirX * hitDist,
            eye.y + dirY * hitDist,
            eye.z + dirZ * hitDist
        )
    }

    private fun angleToEntity(player: LocalPlayer, target: Entity): Float {
        val eye = Vector3f.from(player.vec3Position.x, player.vec3Position.y + eyeHeight, player.vec3Position.z)
        val center = Vector3f.from(target.vec3Position.x, target.vec3Position.y + 0.9f, target.vec3Position.z)
        val dx = (center.x - eye.x).toDouble()
        val dz = (center.z - eye.z).toDouble()
        val targetYaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        return abs(wrapAngle(targetYaw - player.vec3Rotation.y))
    }

    private fun wrapAngle(angle: Float): Float {
        var a = angle % 360f
        if (a >= 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    private fun scheduleNextClick(nowNano: Long) {
        lastAttackNano = nowNano
        val lo = min(minCps, maxCps).coerceIn(1, 25)
        val hi = max(minCps, maxCps).coerceIn(lo, 25)
        clickCounter++

        val delayMs = when (clickPattern) {
            ClickPattern.HUMAN_NORMAL -> {
                val g = ((Random.nextFloat() + Random.nextFloat() + Random.nextFloat()) / 3f)
                val cps = lo + (hi - lo) * g + randomJitter()
                (1000f / cps.coerceIn(1f, 30f)).toLong()
            }
            ClickPattern.JITTER -> {
                val highBias = if (Random.nextFloat() < 0.7f) hi else (lo + hi) / 2
                val cps = highBias + randomJitter()
                (1000f / cps.coerceIn(1f, 32f)).toLong()
            }
            ClickPattern.BUTTERFLY -> {
                if (clickCounter % 2 == 0) {
                    Random.nextLong(28L, 52L)
                } else {
                    val base = (1000f / ((lo + hi) / 2f).coerceAtLeast(1f)).toLong()
                    (base + Random.nextLong(-12L, 38L)).coerceAtLeast(45L)
                }
            }
            ClickPattern.BURST -> {
                if (burstRemaining <= 0) {
                    burstRemaining = Random.nextInt(3, 6)
                    Random.nextLong(145L, 260L)
                } else {
                    burstRemaining--
                    val cps = hi + randomJitter() * 0.5f
                    (1000f / cps.coerceIn(1f, 30f)).toLong()
                }
            }
            ClickPattern.DRAG_SHORT -> {
                val phase = clickCounter % 5
                if (phase == 0) Random.nextLong(130L, 210L) else Random.nextLong(35L, 62L)
            }
            ClickPattern.EXPONENTIAL -> {
                val u = Random.nextDouble().coerceIn(0.05, 0.99)
                val mean = (lo + hi) / 2.0
                val cps = (mean * (-kotlin.math.ln(u))).coerceIn(lo.toDouble(), hi.toDouble() + 2.0)
                (1000.0 / cps).toLong()
            }
            ClickPattern.SINE_WAVE -> {
                wavePhase += 0.35
                val norm = (sin(wavePhase) + 1.0) / 2.0
                val cps = lo + (hi - lo) * norm + randomJitter() * 0.5f
                (1000.0 / cps.coerceIn(1.0, 30.0)).toLong()
            }
            ClickPattern.STUTTER -> {
                if (clickCounter % Random.nextInt(4, 7) == 0) {
                    Random.nextLong(140L, 240L)
                } else {
                    val cps = lo + Random.nextFloat() * (hi - lo)
                    (1000f / cps.coerceIn(1f, 30f)).toLong()
                }
            }
        }

        // Occasional human hesitation or quick double tap
        val finalMs = if (spikeChance > 0 && Random.nextInt(100) < spikeChance) {
            if (Random.nextBoolean()) delayMs + Random.nextLong(35L, 95L)
            else (delayMs - Random.nextLong(15L, 35L)).coerceAtLeast(32L)
        } else {
            delayMs.coerceAtLeast(28L)
        }

        nextDelayNanos = finalMs * 1_000_000L
    }

    private fun randomJitter(): Float {
        if (cpsJitter <= 0) return 0f
        return (Random.nextFloat() * 2f - 1f) * cpsJitter
    }

    enum class PriorityMode {
        SMART,
        DISTANCE,
        FOV
    }

    enum class RotationMode {
        HUMAN,
        SMOOTH,
        LAZY,
        ADAPTIVE,
        NONE
    }

    enum class AimPoint {
        ADAPTIVE,
        CLOSEST,
        CHEST,
        BODY,
        HEAD
    }

    enum class ClickPattern {
        HUMAN_NORMAL,
        JITTER,
        BUTTERFLY,
        BURST,
        DRAG_SHORT,
        EXPONENTIAL,
        SINE_WAVE,
        STUTTER
    }
}