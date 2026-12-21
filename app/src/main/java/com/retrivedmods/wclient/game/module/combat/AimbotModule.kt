package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.ActionBarManager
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

/**
 * Aimbot.
 *
 * Turns the view that is sent to the server toward the best target. It only writes the rotation of
 * the outgoing input packet (the same way KillAura does), your own screen is not moved.
 *
 * Aim Part   : HEAD / CHEST / FEET point of the hitbox.
 * Priority   : ANGLE (closest to where you look), DISTANCE or HEALTH.
 * FOV        : only targets inside this view cone are considered (360 = all around).
 * Smoothing  : 1.0 snaps to the target, lower values turn in steps.
 * Max Turn   : upper limit of degrees turned per packet.
 * Predict    : leads a moving target (useful for projectiles such as bow / snowball).
 * Sticky     : keep the same target until it leaves range / FOV.
 * Weapon Only: only aim while holding a sword, axe, mace, trident, bow or crossbow.
 * Lock Pitch : only turn left/right, never up/down.
 */
class AimbotModule : Module("aimbot", ModuleCategory.Combat) {

    enum class AimPart { HEAD, CHEST, FEET }
    enum class Priority { ANGLE, DISTANCE, HEALTH }

    private val targetPlayers by boolValue("target_players", true)
    private val targetMobs by boolValue("target_mobs", false)
    private val antiBot by boolValue("anti_bot", true)

    private val rangeValue by floatValue("range", 12f, 3f..50f)
    private val fovValue by floatValue("fov", 90f, 10f..360f)
    private val smoothing by floatValue("smoothing", 0.35f, 0.05f..1f)
    private val maxTurn by floatValue("max_turn", 60f, 5f..180f)
    private val aimPart by enumValue("aim_part", AimPart.CHEST, AimPart::class.java)
    private val priority by enumValue("priority", Priority.ANGLE, Priority::class.java)
    private val predict by boolValue("predict", false)
    private val predictTicks by floatValue("predict_ticks", 3f, 1f..10f)
    private val sticky by boolValue("sticky", false)
    private val weaponOnly by boolValue("weapon_only", false)
    private val lockPitch by boolValue("lock_pitch", false)
    private val showTarget by boolValue("target_info", false)

    private var aimPitch = 0f
    private var aimYaw = 0f
    private var aiming = false
    private var stickyId = -1L
    private var infoShown = false
    private var lastInfoTime = 0L
    private val lastPos = HashMap<Long, Vector3f>()
    private val velocity = HashMap<Long, Vector3f>()

    override val suffix: String?
        get() = aimPart.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onDisabled() {
        super.onDisabled()
        reset()
        clearInfo()
    }

    override fun onDisconnect(reason: String) {
        reset()
    }

    private fun reset() {
        aiming = false
        stickyId = -1L
        lastPos.clear()
        velocity.clear()
    }

    private fun clearInfo() {
        if (!infoShown) return
        infoShown = false
        ActionBarManager.removeModule("aimbot")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packets -------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        val origin = packet.position ?: return
        val look = packet.rotation ?: return // x = pitch, y = yaw

        trackVelocities()

        if (weaponOnly && !isHoldingWeapon()) {
            aiming = false
            clearInfo()
            return
        }

        val target = pickTarget(origin, look.x, look.y)
        if (target == null) {
            aiming = false
            stickyId = -1L
            clearInfo()
            return
        }
        if (sticky) stickyId = target.runtimeEntityId

        val (wantPitch, wantYaw) = anglesTo(origin, aimPoint(target))

        if (!aiming) {
            aimPitch = look.x
            aimYaw = look.y
            aiming = true
        }

        val stepYaw = (wrapDegrees(wantYaw - aimYaw) * smoothing).coerceIn(-maxTurn, maxTurn)
        aimYaw += stepYaw
        if (!lockPitch) {
            val stepPitch = ((wantPitch - aimPitch) * smoothing).coerceIn(-maxTurn, maxTurn)
            aimPitch += stepPitch
        } else {
            aimPitch = look.x
        }

        packet.rotation = Vector3f.from(aimPitch.coerceIn(-90f, 90f), aimYaw, aimYaw)

        if (showTarget) updateInfo(target)
    }

    // ---- targeting -----------------------------------------------------------------------

    private fun pickTarget(origin: Vector3f, lookPitch: Float, lookYaw: Float): Entity? {
        val me = session.localPlayer

        val candidates = session.level.entityMap.values
            .filter { it.distance(me) <= rangeValue }
            .filter { it.isTarget() }
            .filter { angleOff(origin, aimPoint(it), lookPitch, lookYaw) <= fovValue / 2f }

        if (candidates.isEmpty()) return null

        if (sticky) {
            candidates.firstOrNull { it.runtimeEntityId == stickyId }?.let { return it }
        }

        return when (priority) {
            Priority.ANGLE -> candidates.minByOrNull { angleOff(origin, aimPoint(it), lookPitch, lookYaw) }
            Priority.DISTANCE -> candidates.minByOrNull { it.distance(me) }
            Priority.HEALTH -> candidates.minByOrNull {
                it.attributes["minecraft:health"]?.value ?: Float.MAX_VALUE
            }
        }
    }

    private fun Entity.isTarget(): Boolean = when (this) {
        is LocalPlayer -> false
        is Player -> targetPlayers &&
                !FriendManager.isFriend(uuid) &&
                !(antiBot && isBot())
        is EntityUnknown -> targetMobs && identifier in MobList.mobTypes
        else -> false
    }

    private fun Player.isBot(): Boolean {
        val entry = session.level.playerMap[this.uuid] ?: return true
        val name = entry.name?.toString() ?: ""
        if (name.isBlank()) return true
        val xuid = entry.xuid ?: ""
        return xuid.isEmpty() || xuid == "0"
    }

    private fun isHoldingWeapon(): Boolean {
        val id = session.localPlayer.inventory.hand.definition?.identifier()?.lowercase() ?: return false
        return id.endsWith("_sword") ||
                id.endsWith("_axe") ||
                id == "minecraft:mace" ||
                id == "minecraft:trident" ||
                id == "minecraft:bow" ||
                id == "minecraft:crossbow"
    }

    // ---- maths ---------------------------------------------------------------------------

    /** Keeps a per-tick velocity for every entity, used by the Predict option. */
    private fun trackVelocities() {
        for (e in session.level.entityMap.values) {
            val now = Vector3f.from(e.posX, e.posY, e.posZ)
            val old = lastPos[e.runtimeEntityId]
            if (old != null) {
                val v = now.sub(old)
                // Ignore teleports (very large jumps).
                velocity[e.runtimeEntityId] =
                    if (abs(v.x) < 3f && abs(v.z) < 3f && abs(v.y) < 3f) v else Vector3f.ZERO
            }
            lastPos[e.runtimeEntityId] = now
        }
        if (lastPos.size > 512) {
            val alive = session.level.entityMap.keys
            lastPos.keys.retainAll(alive)
            velocity.keys.retainAll(alive)
        }
    }

    /** Point of the hitbox to aim at. Player positions are eye level, mobs are feet level. */
    private fun aimPoint(entity: Entity): Vector3f {
        val isPlayer = entity is Player
        val y = when (aimPart) {
            AimPart.HEAD -> if (isPlayer) entity.posY else entity.posY + 1.5f
            AimPart.CHEST -> if (isPlayer) entity.posY - 0.6f else entity.posY + 0.8f
            AimPart.FEET -> if (isPlayer) entity.posY - 1.5f else entity.posY + 0.1f
        }
        var x = entity.posX
        var z = entity.posZ
        var yy = y
        if (predict) {
            velocity[entity.runtimeEntityId]?.let {
                x += it.x * predictTicks
                z += it.z * predictTicks
                yy += it.y * predictTicks
            }
        }
        return Vector3f.from(x, yy, z)
    }

    /** (pitch, yaw) in degrees looking from [origin] at [point]. */
    private fun anglesTo(origin: Vector3f, point: Vector3f): Pair<Float, Float> {
        val dx = point.x - origin.x
        val dy = point.y - origin.y
        val dz = point.z - origin.z
        val horizontal = sqrt(dx * dx + dz * dz)
        val yaw = Math.toDegrees(atan2(-dx.toDouble(), dz.toDouble())).toFloat()
        val pitch = -Math.toDegrees(atan2(dy.toDouble(), horizontal.toDouble())).toFloat()
        return pitch to yaw
    }

    /** Angular distance between the current view and the direction to [point]. */
    private fun angleOff(origin: Vector3f, point: Vector3f, pitch: Float, yaw: Float): Float {
        val (wantPitch, wantYaw) = anglesTo(origin, point)
        val dy = wrapDegrees(wantYaw - yaw)
        val dp = wantPitch - pitch
        return sqrt(dy * dy + dp * dp)
    }

    private fun wrapDegrees(value: Float): Float {
        var d = value % 360f
        if (d >= 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    // ---- hud -----------------------------------------------------------------------------

    private fun updateInfo(target: Entity) {
        val now = System.currentTimeMillis()
        if (now - lastInfoTime < 250L) return
        lastInfoTime = now

        val name = when (target) {
            is Player -> target.username
            is EntityUnknown -> target.identifier.substringAfter(':')
            else -> "entity"
        }
        val dist = target.distance(session.localPlayer)
        infoShown = true
        ActionBarManager.updateModule(
            "aimbot",
            "§bAim: §f$name §7| §f${String.format("%.1f", dist)}m"
        )
        ActionBarManager.display(session)
    }
}
