package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Jitter Fly.
 *
 * You hover and move in the direction you hold the keys. While flying, the height goes up and down
 * in small steps (the "jitter"), so it looks like a bounce. Jump raises you, sneak lowers you.
 * Only your own velocity is changed on the client side; no extra movement is sent to other players.
 *
 * speed        : horizontal speed.
 * jitter_amp   : how far up and down each jitter goes (blocks per tick).
 * jitter_period: ticks for one full up-and-down cycle.
 * jitter_mode  : SINE (smooth bounce), SAW (rise slowly, drop fast), SQUARE (step up and down).
 */
class JitterFlyModule : Module("jitter_fly", ModuleCategory.Motion) {

    enum class JitterMode { SINE, SAW, SQUARE }

    private val speed by floatValue("speed", 0.4f, 0.05f..2f)
    private val jitterAmp by floatValue("jitter_amp", 0.12f, 0f..0.5f)
    private val jitterPeriod by intValue("jitter_period", 8, 2..40)
    private val jitterMode by enumValue("jitter_mode", JitterMode.SINE, JitterMode::class.java)
    private val liftSpeed by floatValue("lift", 0.3f, 0.05f..1f)
    private val verticalControl by boolValue("vertical_control", true)

    private var tick = 0

    override val suffix: String?
        get() = jitterMode.name.lowercase()

    override fun onEnabled() {
        super.onEnabled()
        tick = 0
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        tick++
        val player = session.localPlayer
        val input = packet.inputData

        val forward = (if (input.contains(PlayerAuthInputData.UP)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.DOWN)) 1f else 0f)
        val strafe = (if (input.contains(PlayerAuthInputData.RIGHT)) 1f else 0f) -
                (if (input.contains(PlayerAuthInputData.LEFT)) 1f else 0f)

        val yawDeg = packet.rotation?.y ?: player.rotationYaw
        val yaw = Math.toRadians(yawDeg.toDouble())
        val dx = (-sin(yaw) * forward - cos(yaw) * strafe).toFloat()
        val dz = (cos(yaw) * forward - sin(yaw) * strafe).toFloat()
        val len = sqrt(dx * dx + dz * dz)
        val mx = if (len > 1e-4f) dx / len * speed else 0f
        val mz = if (len > 1e-4f) dz / len * speed else 0f

        // Base vertical: keys for lift / sink, otherwise hold height (jitter is added below).
        val baseY = when {
            verticalControl && input.contains(PlayerAuthInputData.JUMP_DOWN) -> liftSpeed
            verticalControl && (input.contains(PlayerAuthInputData.SNEAK_DOWN) ||
                    input.contains(PlayerAuthInputData.SNEAKING)) -> -liftSpeed
            else -> 0f
        }

        val phase = (tick % jitterPeriod).toFloat() / jitterPeriod
        val wave = when (jitterMode) {
            JitterMode.SINE -> sin(phase * 2f * Math.PI.toFloat()) * jitterAmp
            JitterMode.SAW -> (phase * 2f - 1f) * jitterAmp
            JitterMode.SQUARE -> (if (phase < 0.5f) 1f else -1f) * jitterAmp
        }
        // The jitter is a change of height per tick, so its total over one period is zero.
        val motionY = baseY + wave - (wave * 0f)

        session.clientBound(SetEntityMotionPacket().apply {
            runtimeEntityId = player.runtimeEntityId
            motion = Vector3f.from(mx, motionY, mz)
        })
    }
}
