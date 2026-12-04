package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Damage Fly.
 *
 * Nothing happens until you take damage (hit, fall, explosion ...) or the server pushes you with a
 * knockback. That starts a flight window of [durationMs]; while it is open every input tick sends a
 * motion update to the client:
 *  - HOVER : gravity is cancelled, you hold your height (jump = up, sneak = down).
 *  - GLIDE : you only fall very slowly.
 * Horizontal speed follows the keys you hold and the direction you look.
 */
class DamageFlyModule : Module("damage_fly", ModuleCategory.Motion) {

    enum class FlyMode { HOVER, GLIDE }

    private val flyMode by enumValue("mode", FlyMode.HOVER, FlyMode::class.java)
    private val speed by floatValue("speed", 0.8f, 0.1f..2f)
    private val lift by floatValue("lift", 0.35f, 0.05f..1f)
    private val durationMs by intValue("duration_ms", 1800, 200..8000)
    private val triggerOnHurt by boolValue("trigger_on_hurt", true)
    private val triggerOnKnockback by boolValue("trigger_on_knockback", true)
    private val verticalControl by boolValue("vertical_control", true)

    private var activeUntil = 0L

    override val suffix: String?
        get() = flyMode.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onDisabled() {
        super.onDisabled()
        activeUntil = 0L
    }

    override fun onDisconnect(reason: String) {
        activeUntil = 0L
    }

    private fun start() {
        activeUntil = System.currentTimeMillis() + durationMs
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet
        val player = session.localPlayer

        if (packet is EntityEventPacket) {
            if (triggerOnHurt && packet.type == EntityEventType.HURT &&
                packet.runtimeEntityId == player.runtimeEntityId
            ) {
                start()
            }
            return
        }

        if (packet is SetEntityMotionPacket) {
            val m = packet.motion
            if (triggerOnKnockback && m != null && packet.runtimeEntityId == player.runtimeEntityId) {
                val strength = sqrt(m.x * m.x + m.y * m.y + m.z * m.z)
                if (strength > 0.2f) start()
            }
            return
        }

        if (packet is PlayerAuthInputPacket) {
            if (System.currentTimeMillis() >= activeUntil) return
            applyFlight(packet)
        }
    }

    private fun applyFlight(packet: PlayerAuthInputPacket) {
        val player = session.localPlayer
        val input = packet.inputData

        val forward = (if (input.contains(PlayerAuthInputData.UP)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.DOWN)) 1f else 0f)
        val strafe = (if (input.contains(PlayerAuthInputData.RIGHT)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.LEFT)) 1f else 0f)

        var motionX = player.motionX * 0.9f
        var motionZ = player.motionZ * 0.9f

        if (forward != 0f || strafe != 0f) {
            val yawDeg = packet.rotation?.y ?: player.rotationYaw
            val yaw = Math.toRadians(yawDeg.toDouble())
            // forward = (-sin, cos); right = (-cos, -sin)
            var dx = (-sin(yaw) * forward - cos(yaw) * strafe).toFloat()
            var dz = (cos(yaw) * forward - sin(yaw) * strafe).toFloat()
            val len = sqrt(dx * dx + dz * dz)
            if (len > 1e-4f) {
                dx /= len
                dz /= len
                motionX = dx * speed
                motionZ = dz * speed
            }
        }

        val jumping = input.contains(PlayerAuthInputData.JUMP_DOWN)
        val sneaking = input.contains(PlayerAuthInputData.SNEAK_DOWN) || input.contains(PlayerAuthInputData.SNEAKING)

        val motionY = when {
            verticalControl && jumping -> lift
            verticalControl && sneaking -> -lift
            flyMode == FlyMode.HOVER -> 0f
            else -> player.motionY.coerceAtLeast(-0.05f)
        }

        session.clientBound(SetEntityMotionPacket().apply {
            runtimeEntityId = player.runtimeEntityId
            motion = Vector3f.from(motionX, motionY, motionZ)
        })
    }
}
