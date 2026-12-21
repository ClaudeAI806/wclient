package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.ActionBarManager
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.*
import com.retrivedmods.wclient.game.friend.FriendManager
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * KillAura v3.
 *
 * Targets      : Players / Mobs / Other (each can be switched on separately).
 * Aura Type    : NEAREST (closest only), SWITCH (rotates through targets), MULTI (all in range).
 * Swing        : play the swing animation / sound.
 * Hurt Check   : skip entities that are still inside their post-hit invulnerability window.
 * Simulate Native Attack : vanilla-like packet pattern (swing first, hit offset inside the hitbox).
 * Rotations    : the outgoing input packet looks at the target on attack ticks.
 * Target Lock  : keep hitting the same target until it leaves range.
 * Raycast      : only attack what the (aim) ray actually hits.
 * Auto Critical: fake a falling state on the attack tick.
 *
 * New in v3:
 * Weapon Only  : only attack while holding a sword / axe / mace / trident.
 * FOV          : ignore targets outside a view cone (360 = all around).
 * Switch Delay : minimum time between target changes in SWITCH mode.
 * Aim Smoothing: LOCK mode turns toward the target in steps instead of snapping (1.0 = instant).
 * Direct Hit   : every attack is aimed at the centre of the target hitbox (always lands, no ray test).
 * Target Info  : shows name / health / distance of the current target in the action bar.
 */
class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    enum class AuraType { NEAREST, SWITCH, MULTI }

    /** LOCK = instant aim, APPROXIMATE = touch-screen like aim (idea from ProtoHax), NONE = never rotate. */
    enum class RotationMode { NONE, LOCK, APPROXIMATE }

    enum class PriorityMode { DISTANCE, HEALTH, DIRECTION }

    // ---- targets -------------------------------------------------------------------------
    private val targetPlayers by boolValue("target_players", true)
    private val targetMobs by boolValue("target_mobs", false)
    private val targetOther by boolValue("target_other", false)
    private val antiBot by boolValue("anti_bot", true)

    // ---- aura ----------------------------------------------------------------------------
    private val auraType by enumValue("aura_type", AuraType.NEAREST, AuraType::class.java)
    private val rangeValue by floatValue("range", 7f, 2f..10f)
    private val cpsMin by intValue("cps_min", 12, 1..30)
    private val cpsMax by intValue("cps_max", 18, 1..30)
    private val packets by intValue("packets", 1, 1..10)
    private val maxTargets by intValue("max_targets", 5, 1..10)

    private val swing by boolValue("swing", true)
    private val hurtCheck by boolValue("hurt_check", false)
    private val hurtWindowMs by intValue("hurt_window_ms", 450, 100..1000)
    private val simulateNative by boolValue("simulate_native_attack", false)
    private val rotationMode by enumValue("rotation_mode", RotationMode.LOCK, RotationMode::class.java)
    private val priorityMode by enumValue("priority_mode", PriorityMode.DISTANCE, PriorityMode::class.java)
    private val reversePriority by boolValue("reverse_priority", false)
    private val failRate by floatValue("fail_rate", 0f, 0f..1f)
    private val targetLock by boolValue("target_lock", false)

    // Only attack the entity that is under the crosshair (ray vs. hitbox)
    private val raycast by boolValue("raycast", true)
    private val raycastExpand by floatValue("raycast_expand", 0.15f, 0f..0.6f)

    // Fake a falling state on the attack tick so the hit counts as a critical
    private val autoCritical by boolValue("auto_critical", true)

    // ---- v3 additions --------------------------------------------------------------------
    private val weaponOnly by boolValue("weapon_only", false)
    private val fovValue by floatValue("fov", 360f, 30f..360f)
    private val switchDelayMs by intValue("switch_delay_ms", 150, 0..1000)
    private val aimSmooth by floatValue("aim_smoothing", 1f, 0.1f..1f)
    private val showTargetInfo by boolValue("target_info", false)
    private val directHit by boolValue("direct_hit", false)

    // ---- extras (kept from the old version) ------------------------------------------------
    private val tpAuraEnabled by boolValue("tp_aura", false)
    private val teleportBehind by boolValue("tp_behind", false)
    private val tpSpeed by intValue("tp_speed", 100, 10..500)
    private val tpYOffset by intValue("tp_y_offset", 1, -10..10)
    private val keepDistance by floatValue("keep_distance", 1.2f, 0.5f..10f)

    private val strafe by boolValue("strafe", false)
    private val strafeSpeed by floatValue("strafe_speed", 2.5f, 1f..4f)
    private val strafeRadius by floatValue("strafe_radius", 2.5f, 1f..6f)

    // ---- state ---------------------------------------------------------------------------
    private var lastAttackTime = 0L
    private var currentDelay = 60L
    private var aimPitch = 0f
    private var aimYaw = 0f
    private var aimInit = false
    private var tpCooldown = 0L
    private var strafeAngle = 0f
    private var lockedTargetId = -1L
    private var switchIndex = 0
    private var lastSwitchTime = 0L
    private var lastInfoTime = 0L
    private var infoShown = false
    private val hurtTimes = HashMap<Long, Long>()

    override val suffix: String?
        get() = auraType.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onDisabled() {
        super.onDisabled()
        reset()
        clearTargetInfo()
    }

    override fun onDisconnect(reason: String) {
        reset()
    }

    private fun reset() {
        aimInit = false
        lockedTargetId = -1L
        switchIndex = 0
        lastSwitchTime = 0L
        hurtTimes.clear()
    }

    private fun clearTargetInfo() {
        infoShown = false
        ActionBarManager.removeModule("killaura")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packet handling -----------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet

        if (packet is EntityEventPacket) {
            trackHurt(packet)
            return
        }
        if (packet !is PlayerAuthInputPacket) return

        val now = System.currentTimeMillis()
        if (now - lastAttackTime < currentDelay) return

        if (weaponOnly && !isHoldingWeapon()) {
            aimInit = false
            if (infoShown) clearTargetInfo()
            return
        }

        val targets = pickTargets(now)
        if (targets.isEmpty()) {
            if (infoShown) clearTargetInfo()
            aimInit = false
            return
        }

        if (showTargetInfo) updateTargetInfo(targets.first(), now)

        // Rotation used both for the ray test and (optionally) written into the packet.
        var aim = when (rotationMode) {
            RotationMode.NONE -> null
            RotationMode.LOCK -> smoothAim(targets.first())
            RotationMode.APPROXIMATE -> approximateAim(targets.first())
        }
        if (directHit && aim == null) aim = aimAngles(targets.first())
        if (aim != null) {
            packet.rotation = Vector3f.from(aim.first, aim.second, aim.second)
        }

        val hits = if (raycast && !directHit) targets.filter { rayHits(it, aim) } else targets
        if (hits.isEmpty()) return

        if (autoCritical) applyCritical(packet)

        for (target in hits) {
            if (tpAuraEnabled && now - tpCooldown >= tpSpeed) {
                teleportTo(target)
                tpCooldown = now
            }

            // A deliberate miss: swing only, like a real player who clicks past the target.
            if (failRate > 0f && Random.nextFloat() < failRate) {
                if (swing) session.localPlayer.swing()
                continue
            }

            repeat(packets) { attackOnce(target) }

            if (strafe) strafeAroundTarget(target)
        }

        lastAttackTime = now
        val low = minOf(cpsMin, cpsMax).coerceAtLeast(1)
        val high = maxOf(cpsMin, cpsMax).coerceAtLeast(low)
        currentDelay = 1000L / Random.nextInt(low, high + 1)
    }

    private fun trackHurt(packet: EntityEventPacket) {
        if (packet.type != EntityEventType.HURT) return
        val now = System.currentTimeMillis()
        hurtTimes[packet.runtimeEntityId] = now
        if (hurtTimes.size > 256) {
            hurtTimes.entries.removeAll { now - it.value > 5000L }
        }
    }

    private fun isHurtRecently(entity: Entity, now: Long): Boolean {
        val t = hurtTimes[entity.runtimeEntityId] ?: return false
        return now - t < hurtWindowMs
    }

    // ---- attacking -----------------------------------------------------------------------

    private fun attackOnce(target: Entity) {
        val player = session.localPlayer
        if (directHit) {
            // Hit the middle of the hitbox (same chest-height point we aim at).
            val centerY = if (target is Player) -0.6f else 0.8f
            player.attack(target, swing, Vector3f.from(0f, centerY, 0f))
        } else if (simulateNative) {
            // Vanilla clients hit somewhere inside the hitbox, never exactly (0,0,0).
            val click = Vector3f.from(
                Random.nextFloat() * 0.4f - 0.2f,
                0.3f + Random.nextFloat() * 0.5f,
                Random.nextFloat() * 0.4f - 0.2f
            )
            player.attack(target, swing, click)
        } else {
            player.attack(target, swing)
        }
    }

    /** Marks the outgoing input packet as "in the air, moving down" so the server treats the hit as a crit. */
    private fun applyCritical(packet: PlayerAuthInputPacket) {
        if (!packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)) return // already airborne
        if (packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)) return

        packet.inputData.remove(PlayerAuthInputData.VERTICAL_COLLISION)
        packet.position = packet.position.add(0f, 0.11f, 0f)
        packet.delta?.let { packet.delta = Vector3f.from(it.x, -0.08f, it.z) }
    }

    // ---- v3 helpers ----------------------------------------------------------------------

    private fun isHoldingWeapon(): Boolean {
        val id = session.localPlayer.inventory.hand.definition?.identifier()?.lowercase() ?: return false
        return id.endsWith("_sword") ||
                id.endsWith("_axe") ||
                id == "minecraft:mace" ||
                id == "minecraft:trident"
    }

    private fun inFov(entity: Entity, player: LocalPlayer): Boolean {
        if (fovValue >= 360f) return true
        val look = player.vec3Rotation // x = pitch, y = yaw
        val wanted = aimAngles(entity)
        val yawDiff = abs(wrapDegrees(wanted.second - look.y))
        return yawDiff <= fovValue / 2f
    }

    /** LOCK aim, optionally smoothed. aim_smoothing = 1.0 snaps to the target. */
    private fun smoothAim(entity: Entity): Pair<Float, Float> {
        val full = aimAngles(entity)
        if (aimSmooth >= 0.999f) {
            aimPitch = full.first
            aimYaw = full.second
            aimInit = true
            return full
        }
        val player = session.localPlayer
        if (!aimInit) {
            aimPitch = player.rotationPitch
            aimYaw = player.rotationYaw
            aimInit = true
        }
        aimYaw += wrapDegrees(full.second - aimYaw) * aimSmooth
        aimPitch += (full.first - aimPitch) * aimSmooth
        return aimPitch to aimYaw
    }

    private fun updateTargetInfo(target: Entity, now: Long) {
        if (now - lastInfoTime < 250L) return
        lastInfoTime = now

        val name = when (target) {
            is Player -> target.username
            is EntityUnknown -> target.identifier.substringAfter(':')
            else -> "entity"
        }
        val health = target.attributes["minecraft:health"]?.value
        val dist = target.distance(session.localPlayer)

        val text = buildString {
            append("§c").append(name)
            if (health != null) append(" §7| §f").append(String.format("%.1f", health)).append(" HP")
            append(" §7| §f").append(String.format("%.1f", dist)).append("m")
        }
        infoShown = true
        ActionBarManager.updateModule("killaura", text)
        ActionBarManager.display(session)
    }

    // ---- targeting -----------------------------------------------------------------------

    private fun pickTargets(now: Long): List<Entity> {
        val player = session.localPlayer
        val candidates = session.level.entityMap.values
            .asSequence()
            .filter { it.distance(player) <= rangeValue }
            .filter { it.isTarget() }
            .filter { inFov(it, player) }
            .filter { !hurtCheck || !isHurtRecently(it, now) }
            .toList()
            .let { sortByPriority(it, player) }

        if (candidates.isEmpty()) {
            lockedTargetId = -1L
            return emptyList()
        }

        if (targetLock) {
            val locked = candidates.firstOrNull { it.runtimeEntityId == lockedTargetId }
            if (locked != null) return listOf(locked)
        }

        val chosen: List<Entity> = when (auraType) {
            AuraType.NEAREST -> listOf(candidates.first())
            AuraType.SWITCH -> {
                if (now - lastSwitchTime >= switchDelayMs) {
                    switchIndex = (switchIndex + 1) % candidates.size
                    lastSwitchTime = now
                }
                listOf(candidates[switchIndex % candidates.size])
            }
            AuraType.MULTI -> candidates.take(maxTargets)
        }

        if (targetLock) lockedTargetId = chosen.first().runtimeEntityId
        return chosen
    }

    private fun sortByPriority(list: List<Entity>, player: LocalPlayer): List<Entity> {
        val sorted = when (priorityMode) {
            PriorityMode.DISTANCE -> list.sortedBy { it.distance(player) }
            PriorityMode.HEALTH -> list.sortedBy { it.attributes["minecraft:health"]?.value ?: Float.MAX_VALUE }
            PriorityMode.DIRECTION -> {
                val look = player.vec3Rotation // x = pitch, y = yaw
                list.sortedBy {
                    val angles = aimAngles(it)
                    angleBetween(look.x, look.y, angles.first, angles.second)
                }
            }
        }
        return if (reversePriority) sorted.asReversed() else sorted
    }

    private fun wrapDegrees(value: Float): Float {
        var d = value % 360f
        if (d >= 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    private fun angleBetween(pitch1: Float, yaw1: Float, pitch2: Float, yaw2: Float): Float {
        val dy = wrapDegrees(yaw2 - yaw1)
        val dp = pitch2 - pitch1
        return sqrt(dy * dy + dp * dp)
    }

    /**
     * Touch-screen like aiming (ported from ProtoHax): the view only moves once the target is far
     * enough away from where we already look, and then in uneven steps.
     */
    private fun approximateAim(entity: Entity): Pair<Float, Float> {
        val player = session.localPlayer
        if (!aimInit) {
            aimPitch = player.rotationPitch
            aimYaw = player.rotationYaw
            aimInit = true
        }
        val full = aimAngles(entity)
        val targetPitch = full.first / 2f
        val targetYaw = full.second

        if (angleBetween(aimPitch, aimYaw, targetPitch, targetYaw) >= 50f) {
            aimYaw += wrapDegrees(targetYaw - aimYaw) / 0.8f
            aimPitch += (targetPitch - aimPitch) / 0.6f
        }
        return aimPitch to aimYaw
    }

    private fun Entity.isTarget(): Boolean {
        return when (this) {
            is LocalPlayer -> false
            is Player -> {
                if (!targetPlayers) return false
                if (FriendManager.isFriend(uuid)) return false
                if (antiBot && isBot()) return false
                true
            }
            is EntityUnknown -> if (isMob()) targetMobs else targetOther
            else -> false
        }
    }

    private fun Player.isBot(): Boolean {
        if (this is LocalPlayer) return false

        val playerListEntry = session.level.playerMap[this.uuid] ?: return true

        val name = playerListEntry.name?.toString() ?: ""
        if (name.isBlank()) return true

        val xuid = playerListEntry.xuid ?: ""
        if (xuid.isEmpty() || xuid == "0") return true

        return false
    }

    private fun EntityUnknown.isMob(): Boolean {
        return this.identifier in MobList.mobTypes
    }

    // ---- aiming / ray --------------------------------------------------------------------

    /** The point we aim at: chest height. Player positions are eye level, mobs are feet level. */
    private fun aimPoint(entity: Entity): Vector3f {
        val y = if (entity is Player) entity.posY - 0.6f else entity.posY + 0.8f
        return Vector3f.from(entity.posX, y, entity.posZ)
    }

    /** Returns (pitch, yaw) in degrees looking from our eye position at the target. */
    private fun aimAngles(entity: Entity): Pair<Float, Float> {
        val origin = session.localPlayer.vec3Position
        val point = aimPoint(entity)
        val dx = point.x - origin.x
        val dy = point.y - origin.y
        val dz = point.z - origin.z
        val horizontal = sqrt(dx * dx + dz * dz)

        val yaw = Math.toDegrees(atan2(-dx.toDouble(), dz.toDouble())).toFloat()
        val pitch = -Math.toDegrees(atan2(dy.toDouble(), horizontal.toDouble())).toFloat()
        return pitch to yaw
    }

    /** Ray (eye position + look direction) against the target's AABB (slab method). */
    private fun rayHits(entity: Entity, aim: Pair<Float, Float>?): Boolean {
        val me = session.localPlayer
        val origin = me.vec3Position
        val rot = me.vec3Rotation // x = pitch, y = yaw
        val pitchDeg = aim?.first ?: rot.x
        val yawDeg = aim?.second ?: rot.y

        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.toDouble())
        val dx = (-sin(yaw) * cos(pitch)).toFloat()
        val dy = (-sin(pitch)).toFloat()
        val dz = (cos(yaw) * cos(pitch)).toFloat()

        val isPlayer = entity is Player
        val halfW = (if (isPlayer) 0.3f else 0.4f) + raycastExpand
        val height = if (isPlayer) 1.8f else 1.6f
        val baseY = if (isPlayer) entity.posY - 1.62f else entity.posY

        val minX = entity.posX - halfW
        val maxX = entity.posX + halfW
        val minY = baseY - raycastExpand
        val maxY = baseY + height + raycastExpand
        val minZ = entity.posZ - halfW
        val maxZ = entity.posZ + halfW

        var tMin = 0f
        var tMax = rangeValue + 1f

        fun slab(o: Float, d: Float, lo: Float, hi: Float): Boolean {
            if (abs(d) < 1e-6f) return o in lo..hi
            val t1 = (lo - o) / d
            val t2 = (hi - o) / d
            tMin = max(tMin, min(t1, t2))
            tMax = min(tMax, max(t1, t2))
            return tMin <= tMax
        }

        return slab(origin.x, dx, minX, maxX) &&
                slab(origin.y, dy, minY, maxY) &&
                slab(origin.z, dz, minZ, maxZ)
    }

    // ---- movement extras -----------------------------------------------------------------

    private fun teleportTo(entity: Entity) {
        val player = session.localPlayer
        val pos = entity.vec3Position

        val yawRad = Math.toRadians(entity.vec3Rotation.y.toDouble()).toFloat()
        val behind = Vector3f.from(sin(yawRad), 0f, -cos(yawRad)).normalize()

        val tpPos = if (teleportBehind) {
            Vector3f.from(
                pos.x + behind.x * keepDistance,
                pos.y + tpYOffset,
                pos.z + behind.z * keepDistance
            )
        } else {
            val dir = pos.sub(player.vec3Position).normalize()
            Vector3f.from(
                pos.x - dir.x * keepDistance,
                pos.y + tpYOffset,
                pos.z - dir.z * keepDistance
            )
        }

        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                position = tpPos
                rotation = entity.vec3Rotation
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(false)
                tick = player.tickExists
            }
        )
    }

    private fun strafeAroundTarget(entity: Entity) {
        val pos = entity.vec3Position
        strafeAngle += strafeSpeed
        if (strafeAngle >= 360f) strafeAngle -= 360f

        val x = strafeRadius * cos(strafeAngle)
        val z = strafeRadius * sin(strafeAngle)

        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = session.localPlayer.runtimeEntityId
                position = pos.add(x.toFloat(), 0f, z.toFloat())
                rotation = Vector3f.ZERO
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(true)
                tick = session.localPlayer.tickExists
            }
        )
    }
}
