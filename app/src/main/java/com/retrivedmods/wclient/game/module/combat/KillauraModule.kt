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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    // Core targeting & combat
    private val mode by enumValue("mode", AuraMode.SWITCH, AuraMode::class.java)
    private val sortMode by enumValue("sort", SortMode.DISTANCE, SortMode::class.java)
    private val rangeValue by floatValue("range", 5.5f, 2f..10f)
    private val cpsValue by intValue("cps", 14, 1..30)
    private val cpsJitter by intValue("cps_jitter", 2, 0..8)
    private val packets by intValue("packets", 1, 1..8)
    private val maxTargets by intValue("max_targets", 3, 1..6)
    private val silentRotate by boolValue("silent_rotate", true)
    private val fovLimit by floatValue("fov", 180f, 30f..180f)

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

    private var lastAttackTime = 0L
    private var nextAttackDelay = 70L
    private var tpCooldown = 0L
    private var strafeAngleDeg = 0f
    private var switchIndex = 0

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
        nextAttackDelay = computeNextDelay()
        tpCooldown = 0L
        strafeAngleDeg = 0f
        switchIndex = 0
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val targets = searchForTargets()
            if (targets.isEmpty()) return

            val selected = selectTargets(targets)
            val primary = selected.firstOrNull() ?: return

            if (silentRotate) {
                val aim = calculateRotationTo(primary)
                packet.rotation = Vector3f.from(aim.x, aim.y, packet.rotation.z)
            }

            val now = System.currentTimeMillis()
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

    private fun computeNextDelay(): Long {
        val baseCps = cpsValue.coerceAtLeast(1)
        val jitter = if (cpsJitter > 0) Random.nextInt(-cpsJitter, cpsJitter + 1) else 0
        val effectiveCps = (baseCps + jitter).coerceIn(1, 35)
        return (1000L / effectiveCps).coerceAtLeast(25L)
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
        val dx = (to.x - from.x).toDouble()
        val dy = ((to.y + 0.9f) - (from.y + 1.62f)).toDouble()
        val dz = (to.z - from.z).toDouble()
        val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)

        val yaw = (Math.toDegrees(atan2(-dx, dz))).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, horizDist))).toFloat().coerceIn(-90f, 90f)
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun angleTo(target: Entity): Float {
        val aim = calculateRotationTo(target)
        val currentYaw = session.localPlayer.vec3Rotation.y
        var diff = (aim.y - currentYaw) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return kotlin.math.abs(diff)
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
}