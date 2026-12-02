package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.*
import com.retrivedmods.wclient.game.friend.FriendManager
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    private var rangeValue by floatValue("range", 7f, 2f..10f)
    private var cpsValue by intValue("cps", 20, 5..30)
    private var packets by intValue("packets", 1, 1..10)
    private var playersOnly by boolValue("players_only", true)
    private var mobsOnly by boolValue("mobs_only", false)
    private var antiBot by boolValue("anti_bot", true)

    // Only attack the entity that is under the crosshair (ray vs. hitbox)
    private var raycast by boolValue("raycast", true)
    private var raycastExpand by floatValue("raycast_expand", 0.15f, 0f..0.6f)

    // Fake a falling state on the attack tick so the hit counts as a critical
    private var autoCritical by boolValue("auto_critical", true)


    private var tpAuraEnabled by boolValue("tp_aura", false)
    private var teleportBehind by boolValue("tp_behind", false)
    private var tpSpeed by intValue("tp_speed", 100, 10..500)
    private var tpYOffset by intValue("tp_y_offset", 1, -10..10)
    private var keepDistance by floatValue("keep_distance", 1.2f, 0.5f..10f)


    private var strafe by boolValue("strafe", false)
    private val strafeSpeed by floatValue("strafe_speed", 2.5f, 1f..4f)
    private val strafeRadius by floatValue("strafe_radius", 2.5f, 1f..6f)





    private var lastAttackTime = 0L
    private var tpCooldown = 0L
    private var strafeAngle = 0f



    private fun Player.isBot(): Boolean {

        if (this is LocalPlayer) return false


        val playerListEntry = session.level.playerMap[this.uuid] ?: return true


        val name = playerListEntry.name?.toString() ?: ""
        if (name.isBlank()) return true


        val xuid = playerListEntry.xuid ?: ""
        if (xuid.isEmpty() || xuid == "0") return true

        if (name.trim().isEmpty()) return true

        return false
    }



    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled) return
        if (interceptablePacket.packet !is PlayerAuthInputPacket) return

        val now = System.currentTimeMillis()
        val delay = 1000L / cpsValue
        if (now - lastAttackTime < delay) return

        val auth = interceptablePacket.packet as PlayerAuthInputPacket

        var targets = searchForTargets()
        if (raycast) targets = targets.filter { rayHits(it) }
        if (targets.isEmpty()) return

        if (autoCritical) applyCritical(auth)

        for (target in targets) {

            if (target is Player && FriendManager.isFriend(target.uuid)) continue

            if (tpAuraEnabled && now - tpCooldown >= tpSpeed) {
                teleportTo(target)
                tpCooldown = now
            }


            repeat(packets) {
                session.localPlayer.attack(target)
            }

            if (strafe) strafeAroundTarget(target)
        }

        lastAttackTime = now
    }


    /** Marks the outgoing input packet as "in the air, moving down" so the server treats the hit as a crit. */
    private fun applyCritical(packet: PlayerAuthInputPacket) {
        if (!packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)) return // already airborne
        if (packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)) return

        packet.inputData.remove(PlayerAuthInputData.VERTICAL_COLLISION)
        packet.position = packet.position.add(0f, 0.11f, 0f)
        packet.delta?.let { packet.delta = Vector3f.from(it.x, -0.08f, it.z) }
    }

    /** Ray (eye position + look direction) against the target's AABB (slab method). */
    private fun rayHits(entity: Entity): Boolean {
        val me = session.localPlayer
        val origin = me.vec3Position
        val rot = me.vec3Rotation // x = pitch, y = yaw
        val yaw = Math.toRadians(rot.y.toDouble())
        val pitch = Math.toRadians(rot.x.toDouble())
        val dx = (-sin(yaw) * cos(pitch)).toFloat()
        val dy = (-sin(pitch)).toFloat()
        val dz = (cos(yaw) * cos(pitch)).toFloat()

        val isPlayer = entity is Player
        val halfW = (if (isPlayer) 0.3f else 0.4f) + raycastExpand
        val height = if (isPlayer) 1.8f else 1.6f
        val baseY = if (isPlayer) entity.posY - 1.62f else entity.posY

        val minX = entity.posX - halfW; val maxX = entity.posX + halfW
        val minY = baseY - raycastExpand; val maxY = baseY + height + raycastExpand
        val minZ = entity.posZ - halfW; val maxZ = entity.posZ + halfW

        var tMin = 0f
        var tMax = rangeValue + 1f

        fun slab(o: Float, d: Float, lo: Float, hi: Float): Boolean {
            if (kotlin.math.abs(d) < 1e-6f) return o in lo..hi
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

    private fun searchForTargets(): List<Entity> {
        val player = session.localPlayer
        return session.level.entityMap.values
            .filter { it.distance(player) <= rangeValue }
            .filter { it.isTarget() }
            .sortedBy { it.distance(player) }
    }

    private fun Entity.isTarget(): Boolean {
        return when (this) {
            is LocalPlayer -> false
            is Player -> {
                if (!playersOnly) return false


                if (antiBot && isBot()) return false

                true
            }
            is EntityUnknown -> mobsOnly && isMob()
            else -> false
        }
    }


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
                onGround = false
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
                onGround = true
                tick = session.localPlayer.tickExists
            }
        )
    }


    private fun EntityUnknown.isMob(): Boolean {
        return this.identifier in MobList.mobTypes
    }
}