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

class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    // Core targeting
    private val mode by enumValue("mode", AuraMode.SWITCH, AuraMode::class.java)
    private val sortMode by enumValue("sort", SortMode.DISTANCE, SortMode::class.java)
    private val rangeValue by floatValue("range", 5.5f, 2f..10f)
    private val maxTargets by intValue("max_targets", 3, 1..6)
    private val fovLimit by floatValue("fov", 180f, 30f..180f)
    private val packets by intValue("packets", 1, 1..8)

    // Click patterns
    private val clickPattern by enumValue("click_pattern", ClickPattern.RANDOM, ClickPattern::class.java)
    private val minCps by intValue("min_cps", 10, 1..25)
    private val maxCps by intValue("max_cps", 16, 1..30)
    private val cpsJitter by intValue("cps_jitter", 2, 0..8)

    // Rotation & linger
    private val rotationMode by enumValue("rotation_mode", RotationMode.SMOOTH, RotationMode::class.java)
    private val aimPoint by enumValue("aim_point", AimPoint.BODY, AimPoint::class.java)
    private val rotationSpeed by floatValue("rotation_speed", 45f, 5f..180f)
    private val rotationLingerMs by intValue("rotation_linger_ms", 250, 0..1500)
    private val rotationJitter by floatValue("rotation_jitter", 0.5f, 0f..5f)
    private val silentRotate by boolValue("silent_rotate", true)
    private val gcdFix by boolValue("gcd_fix", true)

    // Ray-trace hitbox verification
    private val rayTrace by boolValue("ray_trace", false)
    private val hitboxExpand by floatValue("hitbox_expand", 0.1f, 0f..0.6f)

    // Entity filters
    private val playersOnly by boolValue("players", true)
    private val mobs by boolValue("mobs", false)
    private val antiBot by boolValue("anti_bot", true)

    // Teleport aura
    private val tpAuraEnabled by boolValue("tp_aura", false)
    private val teleportBehind by boolValue("tp_behind", true)
    private val tpSpeed by intValue("tp_speed", 120, 20..500)
    private val tpYOffset by floatValue("tp_y_offset", 0.0f, -5f..5f)
    private val keepDistance by floatValue("keep_distance", 1.8f, 0.5f..6f)

    // Strafe orbit
    private val strafe by boolValue("strafe", false)
    private val strafeSpeed by floatValue("strafe_speed", 8.0f, 1f..25f)
    private val strafeRadius by floatValue("strafe_radius", 2.4f, 1f..5f)

    // Runtime state
    private var lastAttackTime = 0L
    private var nextAttackDelay = 75L
    private var clickCounter = 0
    private var wavePhase = 0.0
    private var tpCooldown = 0L
    private var strafeAngleDeg = 0f
    private var switchIndex = 0

    // Rotation linger state
    private var currentAim: Vector3f? = null
    private var lastAimTime = 0L
    private var lastTargetAim: Vector3f? = null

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
        lastAttackTime = 0L
        nextAttackDelay = 75L
        clickCounter = 0
        wavePhase = 0.0
        tpCooldown = 0L
        strafeAngleDeg = 0f
        switchIndex = 0
        currentAim = null
        lastAimTime = 0L
        lastTargetAim = null
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val now = System.currentTimeMillis()
            val targets = searchForTargets()

            if (targets.isEmpty()) {
                applyLingerRotation(packet, now)
                return
            }

            val selected = selectTargets(targets)
            val primary = selected.firstOrNull() ?: return

            // Compute and apply rotation
            val targetAim = calculateRotationTo(primary)
            lastTargetAim = targetAim
            lastAimTime = now
            val appliedAim = stepRotation(packet.rotation, targetAim)
            currentAim = appliedAim

            if (rotationMode != RotationMode.NONE && silentRotate) {
                packet.rotation = Vector3f.from(appliedAim.x, appliedAim.y, packet.rotation.z)
            }

            // Optional ray-trace check against primary target hitbox
            if (rayTrace && !isRayHittingTarget(primary, appliedAim)) {
                return
            }

            if (now - lastAttackTime < nextAttackDelay) return

            for (target in selected) {
                if (tpAuraEnabled && now - tpCooldown >= tpSpeed) {
                    teleportTo(target)
                    tpCooldown = now
                }

                repeat(packets.coerceIn(1, 8)) {
                    session.localPlayer.attack(target)
                }
            }

            if (strafe) {
                strafeAroundTarget(primary)
            }

            if (mode == AuraMode.SWITCH && targets.size > 1) {
                switchIndex = (switchIndex + 1) % targets.size
            }

            lastAttackTime = now
            nextAttackDelay = computeNextDelay()
        } catch (_: Throwable) {
            // Guard against transient entity/packet state during world transitions
        }
    }

    private fun applyLingerRotation(packet: PlayerAuthInputPacket, now: Long) {
        if (rotationMode == RotationMode.NONE || !silentRotate) {
            currentAim = null
            return
        }
        val lingerTarget = lastTargetAim ?: return
        if (rotationLingerMs > 0 && now - lastAimTime <= rotationLingerMs) {
            val stepped = stepRotation(packet.rotation, lingerTarget)
            currentAim = stepped
            packet.rotation = Vector3f.from(stepped.x, stepped.y, packet.rotation.z)
        } else {
            currentAim = null
            lastTargetAim = null
        }
    }

    private fun computeNextDelay(): Long {
        val lo = min(minCps, maxCps).coerceIn(1, 30)
        val hi = max(minCps, maxCps).coerceIn(lo, 30)
        clickCounter++

        return when (clickPattern) {
            ClickPattern.NORMAL -> {
                val base = (lo + hi) / 2
                val jitter = if (cpsJitter > 0) Random.nextInt(-cpsJitter, cpsJitter + 1) else 0
                (1000L / (base + jitter).coerceIn(1, 35)).coerceAtLeast(20L)
            }
            ClickPattern.RANDOM -> {
                val cps = if (lo == hi) lo else Random.nextInt(lo, hi + 1)
                (1000L / cps.coerceAtLeast(1)).coerceAtLeast(20L)
            }
            ClickPattern.BURST -> {
                if (clickCounter % 4 == 0) {
                    Random.nextLong(140L, 260L)
                } else {
                    (1000L / hi.coerceAtLeast(1)).coerceAtLeast(22L)
                }
            }
            ClickPattern.BUTTERFLY -> {
                if (clickCounter % 2 == 0) {
                    Random.nextLong(22L, 48L)
                } else {
                    (1000L / lo.coerceAtLeast(1)).coerceAtLeast(45L)
                }
            }
            ClickPattern.JITTER -> {
                val base = (lo + hi) / 2f
                val spread = (hi - lo).coerceAtLeast(2).toFloat()
                val eff = (base + (Random.nextFloat() - 0.5f) * spread * 1.4f).coerceIn(1f, 35f)
                (1000f / eff).toLong().coerceAtLeast(20L)
            }
            ClickPattern.DOUBLE -> {
                if (clickCounter % 2 == 0) {
                    Random.nextLong(18L, 38L)
                } else {
                    (1000L / ((lo + hi) / 2).coerceAtLeast(1)).coerceAtLeast(60L)
                }
            }
            ClickPattern.WAVE -> {
                wavePhase = (wavePhase + 0.35) % (Math.PI * 2)
                val t = (sin(wavePhase) * 0.5 + 0.5).toFloat()
                val eff = (lo + (hi - lo) * t).coerceIn(1f, 35f)
                (1000f / eff).toLong().coerceAtLeast(20L)
            }
        }
    }

    private fun stepRotation(fallback: Vector3f, target: Vector3f): Vector3f {
        val base = currentAim ?: fallback
        var nextPitch = target.x
        var nextYaw = target.y

        when (rotationMode) {
            RotationMode.NONE -> return fallback
            RotationMode.SNAP -> {
                // Direct aim to target
            }
            RotationMode.SMOOTH -> {
                val yawDelta = wrapAngle180(target.y - base.y)
                val pitchDelta = target.x - base.x
                val maxStep = rotationSpeed.coerceIn(5f, 180f)
                val smoothFactor = 0.45f
                nextYaw = base.y + (yawDelta * smoothFactor).coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + (pitchDelta * smoothFactor).coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
            RotationMode.LINEAR -> {
                val yawDelta = wrapAngle180(target.y - base.y)
                val pitchDelta = target.x - base.x
                val maxStep = rotationSpeed.coerceIn(5f, 180f)
                nextYaw = base.y + yawDelta.coerceIn(-maxStep, maxStep)
                nextPitch = (base.x + pitchDelta.coerceIn(-maxStep, maxStep)).coerceIn(-90f, 90f)
            }
            RotationMode.RANDOMIZED -> {
                val yawDelta = wrapAngle180(target.y - base.y)
                val pitchDelta = target.x - base.x
                val maxStep = (rotationSpeed * (0.7f + Random.nextFloat() * 0.5f)).coerceIn(5f, 180f)
                val j = rotationJitter.coerceAtLeast(0.25f)
                nextYaw = base.y + yawDelta.coerceIn(-maxStep, maxStep) + (Random.nextFloat() - 0.5f) * j * 2f
                nextPitch = (base.x + pitchDelta.coerceIn(-maxStep, maxStep) + (Random.nextFloat() - 0.5f) * j * 2f)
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

    private fun isRayHittingTarget(target: Entity, rotation: Vector3f): Boolean {
        val eye = session.localPlayer.vec3Position.add(0f, 1.62f, 0f)
        val yawRad = Math.toRadians(rotation.y.toDouble())
        val pitchRad = Math.toRadians(rotation.x.toDouble())

        val dirX = (-sin(yawRad) * cos(pitchRad)).toFloat()
        val dirY = (-sin(pitchRad)).toFloat()
        val dirZ = (cos(yawRad) * cos(pitchRad)).toFloat()

        val pos = target.vec3Position
        val halfW = 0.3f + hitboxExpand
        val minX = pos.x - halfW
        val maxX = pos.x + halfW
        val minY = pos.y - hitboxExpand * 0.5f
        val maxY = pos.y + 1.8f + hitboxExpand
        val minZ = pos.z - halfW
        val maxZ = pos.z + halfW

        val maxDist = rangeValue + 0.5f
        var tMin = 0f
        var tMax = maxDist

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

        return slab(eye.x, dirX, minX, maxX) &&
                slab(eye.y, dirY, minY, maxY) &&
                slab(eye.z, dirZ, minZ, maxZ)
    }

    private fun selectTargets(targets: List<Entity>): List<Entity> {
        return when (mode) {
            AuraMode.SINGLE -> listOf(targets.first())
            AuraMode.SWITCH -> listOf(targets[switchIndex % targets.size])
            AuraMode.MULTI -> targets.take(maxTargets.coerceAtLeast(1))
        }
    }

    private fun searchForTargets(): List<Entity> {
        val player = session.localPlayer
        val maxRange = rangeValue.toDouble()
        val useFov = fovLimit < 179.9f

        val filtered = session.level.entityMap.values
            .asSequence()
            .filter { it.isTarget() }
            .filter { it.distance(player) <= maxRange }
            .filter { !useFov || angleTo(it) <= fovLimit }
            .toList()

        return when (sortMode) {
            SortMode.DISTANCE -> filtered.sortedBy { it.distance(player) }
            SortMode.ANGLE -> filtered.sortedBy { angleTo(it) }
        }
    }

    private fun Entity.isTarget(): Boolean {
        return when (this) {
            is LocalPlayer -> false
            is Player -> {
                if (!playersOnly) return false
                if (FriendManager.isFriend(uuid)) return false
                if (antiBot && isBot()) return false
                true
            }
            is EntityUnknown -> mobs && isMob()
            else -> false
        }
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

    private fun EntityUnknown.isMob(): Boolean {
        return identifier in MobList.mobTypes
    }

    private fun calculateRotationTo(target: Entity): Vector3f {
        val from = session.localPlayer.vec3Position
        val to = target.vec3Position
        val eyeY = from.y + 1.62f

        val targetY = when (aimPoint) {
            AimPoint.HEAD -> to.y + 1.55f
            AimPoint.BODY -> to.y + 0.95f
            AimPoint.FEET -> to.y + 0.25f
            AimPoint.CLOSEST -> eyeY.coerceIn(to.y + 0.1f, to.y + 1.7f)
            AimPoint.RANDOM -> to.y + 0.3f + Random.nextFloat() * 1.25f
        }

        val dx = (to.x - from.x).toDouble()
        val dy = (targetY - eyeY).toDouble()
        val dz = (to.z - from.z).toDouble()
        val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)

        val yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, horizDist))).toFloat().coerceIn(-90f, 90f)
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun wrapAngle180(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    private fun angleTo(target: Entity): Float {
        val aim = calculateRotationTo(target)
        return abs(wrapAngle180(aim.y - session.localPlayer.vec3Rotation.y))
    }

    private fun teleportTo(entity: Entity) {
        val player = session.localPlayer
        val pos = entity.vec3Position

        val tpPos = if (teleportBehind) {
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
                val nx = diff.x / len
                val nz = diff.z / len
                Vector3f.from(
                    pos.x - nx * keepDistance,
                    pos.y + tpYOffset,
                    pos.z - nz * keepDistance
                )
            }
        }

        val aim = calculateRotationTo(entity)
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

        val nextPos = Vector3f.from(pos.x + x, player.vec3Position.y, pos.z + z)
        val aim = calculateRotationTo(entity)

        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = nextPos
                rotation = aim
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(true)
                tick = player.tickExists
            }
        )
    }

    enum class AuraMode {
        SINGLE,
        SWITCH,
        MULTI
    }

    enum class SortMode {
        DISTANCE,
        ANGLE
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
        HEAD,
        BODY,
        FEET,
        CLOSEST,
        RANDOM
    }
}