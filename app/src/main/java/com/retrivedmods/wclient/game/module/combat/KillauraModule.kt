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
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Port of ProtoHax 2.2.1 ModuleKillAura for WClient.
 */
class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    private val minCps by intValue("min_cps", 10, 1..25)
    private val maxCps by intValue("max_cps", 14, 1..30)
    private val rangeValue by floatValue("range", 3.7f, 2.0f..7.0f)
    private val attackMode by enumValue("attack_mode", AttackMode.SINGLE, AttackMode::class.java)
    private val rotationMode by enumValue("rotation_mode", RotationMode.LOCK, RotationMode::class.java)
    private val priorityMode by enumValue("priority_mode", PriorityMode.DISTANCE, PriorityMode::class.java)
    private val reversePriority by boolValue("reverse_priority", false)
    private val failRate by floatValue("fail_rate", 0.0f, 0.0f..1.0f)
    private val playersOnly by boolValue("players_only", true)
    private val mobs by boolValue("mobs", false)
    private val ignoreFriends by boolValue("ignore_friends", true)

    private var lastAttackTime = 0L
    private var nextDelayMs = 80L
    private var lastServerRot: Vector3f? = null

    override fun onEnabled() {
        super.onEnabled()
        lastAttackTime = 0L
        nextDelayMs = 80L
        lastServerRot = null
    }

    override fun onDisabled() {
        super.onDisabled()
        lastAttackTime = 0L
        lastServerRot = null
    }

    override fun onDisconnect(reason: String) {
        lastAttackTime = 0L
        lastServerRot = null
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        try {
            val player = session.localPlayer
            val now = System.currentTimeMillis()
            val entityList = session.level.entityMap.values.filter {
                isTarget(it, player) && it.distance(player) <= rangeValue
            }
            if (entityList.isEmpty()) return

            val aimTarget = selectEntity(player, entityList)

            if (now - lastAttackTime >= nextDelayMs) {
                if (failRate > 0f && Random.nextFloat() <= failRate) {
                    player.swing()
                } else {
                    when (attackMode) {
                        AttackMode.MULTI -> entityList.forEach { player.attack(it) }
                        AttackMode.SINGLE -> player.attack(aimTarget)
                    }
                }
                lastAttackTime = now
                val lo = minOf(minCps, maxCps).coerceIn(1, 30)
                val hi = maxOf(minCps, maxCps).coerceIn(lo, 30)
                val cps = if (lo == hi) lo else Random.nextInt(lo, hi + 1)
                nextDelayMs = (1000L / cps.coerceAtLeast(1)).coerceAtLeast(20L)
            }

            val applied = computeRotation(packet.rotation, player.vec3Position, aimTarget.vec3Position)
            if (applied != null) {
                lastServerRot = applied
                packet.rotation = Vector3f.from(applied.x, applied.y, packet.rotation.z)
            }
        } catch (_: Throwable) {
        }
    }

    private fun isTarget(entity: Entity, player: LocalPlayer): Boolean {
        if (entity === player || entity.runtimeEntityId == player.runtimeEntityId) return false
        return when (entity) {
            is Player -> {
                if (!playersOnly && mobs) false
                else if (ignoreFriends && FriendManager.isFriend(entity.uuid)) false
                else entity.username.isNotBlank()
            }
            is EntityUnknown -> mobs && entity.identifier in MobList.mobTypes
            else -> false
        }
    }

    private fun selectEntity(player: LocalPlayer, entityList: List<Entity>): Entity {
        val sorted = when (priorityMode) {
            PriorityMode.DISTANCE -> entityList.sortedBy { it.distance(player) }
            PriorityMode.HEALTH -> entityList.sortedBy { it.attributes["minecraft:health"]?.value ?: 0f }
            PriorityMode.DIRECTION -> {
                val pRot = player.vec3Rotation
                val pPos = player.vec3Position
                entityList.sortedBy {
                    val to = toRotation(pPos, it.vec3Position)
                    abs(wrapAngle(to.y - pRot.y)) + abs(to.x - pRot.x)
                }
            }
        }
        return if (!reversePriority) sorted.first() else sorted.last()
    }

    private fun computeRotation(current: Vector3f, source: Vector3f, target: Vector3f): Vector3f? {
        return when (rotationMode) {
            RotationMode.NONE -> null
            RotationMode.LOCK -> toRotation(source, target)
            RotationMode.APPROXIMATE -> {
                val raw = toRotation(source, target)
                val aim = Vector3f.from(raw.x / 2f, raw.y, 0f)
                val last = lastServerRot ?: current
                val diff = abs(wrapAngle(aim.y - last.y)) + abs(aim.x - last.x)
                if (diff < 50f) last
                else Vector3f.from(
                    last.x + (aim.x - last.x) * 0.6f,
                    last.y + wrapAngle(aim.y - last.y) * 0.8f,
                    0f
                )
            }
        }
    }

    private fun toRotation(source: Vector3f, target: Vector3f): Vector3f {
        val dx = (target.x - source.x).toDouble()
        val dy = ((target.y + 0.9f) - (source.y + 1.62f)).toDouble()
        val dz = (target.z - source.z).toDouble()
        val hDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001)
        val yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        val pitch = (-Math.toDegrees(atan2(dy, hDist))).toFloat().coerceIn(-89.9f, 89.9f)
        return Vector3f.from(pitch, yaw, 0f)
    }

    private fun wrapAngle(a: Float): Float {
        var angle = a % 360f
        if (angle >= 180f) angle -= 360f
        if (angle < -180f) angle += 360f
        return angle
    }

    enum class AttackMode { SINGLE, MULTI }
    enum class RotationMode { LOCK, APPROXIMATE, NONE }
    enum class PriorityMode { DISTANCE, HEALTH, DIRECTION }
}
