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
 * Speed v2, with movement modes.
 *
 * Each mode changes how fast you move on the ground and in the air, and how high you jump.
 * The module only changes your own velocity on the client side (as the old Speed did); it never
 * sends extra movement to other players.
 *
 * speed    : the base multiplier (used by every mode).
 * mode     : see the MODE enum. Every mode has its own factors below.
 */
class SpeedModule : Module("speed", ModuleCategory.Motion) {

    enum class MODE(val ground: Float, val air: Float, val jumpBoost: Float, val friction: Float) {
        VANILLA(1.00f, 1.00f, 0.00f, 1.00f),      // plain multiplier, no extra logic
        STRAFE(1.10f, 1.06f, 0.00f, 0.99f),      // keeps sideways speed while you turn
        LOW_HOP(1.05f, 1.10f, 0.00f, 0.98f),     // small hops, faster landings
        HOP(1.15f, 1.12f, 0.06f, 0.98f),         // normal hop with a little boost
        FAST_JUMP(1.20f, 1.18f, 0.10f, 0.97f),   // jumps higher and faster
        BHOP(1.25f, 1.20f, 0.08f, 0.99f),        // bunny hop: speed kept after landing
        GROUND(1.30f, 1.00f, 0.00f, 1.00f),      // strong on ground, normal in the air
        AIR_STRAFE(1.00f, 1.25f, 0.04f, 0.995f), // strong in the air
        TIMED_HOP(1.12f, 1.12f, 0.05f, 0.98f),   // hop boost on every 3rd jump
        LOW_JUMP(1.08f, 1.08f, -0.05f, 0.98f),   // lower jumps, steady speed
        SLOW_START(0.85f, 1.00f, 0.00f, 1.00f),  // starts slow, reaches full speed over time
        LONG_JUMP(1.10f, 1.35f, 0.14f, 0.995f),  // long jumps
    }

    private val mode by enumValue("mode", MODE.HOP, MODE::class.java)
    private val speedValue by floatValue("speed", 1.0f, 0.1f..3f)

    private var jumpCount = 0
    private var lastOnGround = false
    private var startTicks = 0

    override val suffix: String?
        get() = mode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        jumpCount = 0
        lastOnGround = false
        startTicks = 0
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        val onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)
        if (lastOnGround && !onGround) jumpCount++
        lastOnGround = onGround

        val player = session.localPlayer
        val moving = packet.inputData.contains(PlayerAuthInputData.UP) ||
                packet.inputData.contains(PlayerAuthInputData.DOWN) ||
                packet.inputData.contains(PlayerAuthInputData.LEFT) ||
                packet.inputData.contains(PlayerAuthInputData.RIGHT)
        if (!moving) {
            startTicks = 0
            return
        }
        startTicks++

        val yawDeg = packet.rotation?.y ?: player.rotationYaw
        val yaw = Math.toRadians(yawDeg.toDouble())
        val forward = (if (packet.inputData.contains(PlayerAuthInputData.UP)) 1f else 0f) -
                (if (packet.inputData.contains(PlayerAuthInputData.DOWN)) 1f else 0f)
        val strafe = (if (packet.inputData.contains(PlayerAuthInputData.RIGHT)) 1f else 0f) -
                (if (packet.inputData.contains(PlayerAuthInputData.LEFT)) 1f else 0f)
        val dx = (-sin(yaw) * forward - cos(yaw) * strafe).toFloat()
        val dz = (cos(yaw) * forward - sin(yaw) * strafe).toFloat()
        val len = sqrt(dx * dx + dz * dz)
        if (len < 1e-4f) return

        val ux = dx / len
        val uz = dz / len
        val factor = when {
            mode == MODE.SLOW_START -> minOf(1f, 0.85f + startTicks * 0.01f) * (if (onGround) mode.ground else mode.air)
            onGround -> mode.ground
            else -> mode.air
        } * speedValue

        // TIMED_HOP and LONG_JUMP use a stronger boost on specific jumps.
        val extraJump = when (mode) {
            MODE.TIMED_HOP -> if (jumpCount % 3 == 0) 0.10f else 0f
            MODE.LONG_JUMP -> if (jumpCount % 2 == 0) 0.08f else 0f
            else -> 0f
        }

        val speed = 0.22f * factor
        val mx = ux * speed
        val mz = uz * speed

        val motionY = if (onGround && packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)) {
            0.42f + mode.jumpBoost + extraJump
        } else {
            player.motionY.toFloat()
        }

        if (mode.friction < 1f && !onGround) {
            player.motionX = player.motionX * mode.friction
            player.motionZ = player.motionZ * mode.friction
        }

        session.clientBound(SetEntityMotionPacket().apply {
            runtimeEntityId = player.runtimeEntityId
            motion = Vector3f.from(mx, motionY, mz)
        })
    }
}
